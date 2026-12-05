package com.velo.player;

import android.Manifest;
import android.app.Activity;
import android.app.RecoverableSecurityException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.IntentSender;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import com.getcapacitor.annotation.ActivityCallback;
import android.content.ContentValues;
import android.content.Intent;
import androidx.core.content.ContextCompat;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.database.Cursor;
import android.net.Uri;
import android.util.Base64;
import java.io.OutputStream;
import android.os.Build;
import android.provider.MediaStore;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import com.getcapacitor.PluginMethod;

@CapacitorPlugin(
    name = "VeloMedia",
    permissions = {
        @Permission(alias = "audio", strings = { Manifest.permission.READ_MEDIA_AUDIO }),
        @Permission(alias = "storage", strings = { Manifest.permission.READ_EXTERNAL_STORAGE }),
        @Permission(alias = "notif", strings = { Manifest.permission.POST_NOTIFICATIONS })
    }
)
public class VeloMedia extends Plugin {

    private String alias() {
        return Build.VERSION.SDK_INT >= 33 ? "audio" : "storage";
    }

    private JSObject granted(boolean g) {
        JSObject o = new JSObject();
        o.put("granted", g);
        return o;
    }

    @PluginMethod
    public void ask(PluginCall call) {
        if (getPermissionState(alias()) == PermissionState.GRANTED) {
            call.resolve(granted(true));
        } else {
            requestPermissionForAlias(alias(), call, "askDone");
        }
    }

    @PermissionCallback
    private void askDone(PluginCall call) {
        call.resolve(granted(getPermissionState(alias()) == PermissionState.GRANTED));
    }

    @PluginMethod
    public void scan(PluginCall call) {
        try {
            JSArray arr = new JSArray();
            String[] cols = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA
            };
            String sel = MediaStore.Audio.Media.IS_RINGTONE + "=0 AND "
                + MediaStore.Audio.Media.IS_NOTIFICATION + "=0 AND "
                + MediaStore.Audio.Media.IS_ALARM + "=0";
            Cursor c = getContext().getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, sel, null,
                MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC");
            if (c != null) {
                while (c.moveToNext()) {
                    String path = c.getString(3);
                    if (path == null) continue;
                    JSObject o = new JSObject();
                    o.put("id", c.getLong(0));
                    o.put("title", c.getString(1));
                    o.put("dur", c.getLong(2) / 1000);
                    o.put("path", path);
                    arr.put(o);
                }
                c.close();
            }
            JSObject ret = new JSObject();
            ret.put("songs", arr);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    private OutputStream out;
    private Uri outUri;

    @PluginMethod
    public void save(PluginCall call) {
        try {
            String name = call.getString("name", "Velo trim");
            String data = call.getString("data", "");
            boolean first = Boolean.TRUE.equals(call.getBoolean("first", false));
            boolean last = Boolean.TRUE.equals(call.getBoolean("last", false));
            if (first) {
                if (Build.VERSION.SDK_INT < 29) {
                    call.reject("Saving needs Android 10 or newer");
                    return;
                }
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".wav");
                v.put(MediaStore.Audio.Media.TITLE, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/Velo");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                outUri = getContext().getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
                out = getContext().getContentResolver().openOutputStream(outUri);
            }
            out.write(Base64.decode(data, Base64.DEFAULT));
            if (last) {
                out.close();
                out = null;
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContext().getContentResolver().update(outUri, v, null, null);
            }
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void installUpdate(final PluginCall call) {
        final String link = call.getString("url", "");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (Build.VERSION.SDK_INT >= 26 && !getContext().getPackageManager().canRequestPackageInstalls()) {
                        Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + getContext().getPackageName()));
                        s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        getContext().startActivity(s);
                        JSObject o = new JSObject();
                        o.put("needsPermission", true);
                        call.resolve(o);
                        return;
                    }
                    File f = new File(getContext().getCacheDir(), "velo-update.apk");
                    HttpURLConnection c = (HttpURLConnection) new URL(link).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.connect();
                    long total = c.getContentLengthLong();
                    InputStream in = c.getInputStream();
                    FileOutputStream fo = new FileOutputStream(f);
                    byte[] buf = new byte[65536];
                    long done = 0;
                    int n;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        fo.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                JSObject pr = new JSObject();
                                pr.put("pct", pct);
                                notifyListeners("dl", pr);
                            }
                        }
                    }
                    fo.close();
                    in.close();
                    android.net.Uri u = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(u, "application/vnd.android.package-archive");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(i);
                    JSObject ok = new JSObject();
                    ok.put("started", true);
                    call.resolve(ok);
                } catch (Exception e) {
                    call.reject(String.valueOf(e.getMessage()));
                }
            }
        }).start();
    }

    static VeloMedia inst;

    @Override
    public void load() {
        inst = this;
    }

    static void emit(String action) {
        if (inst != null) {
            JSObject o = new JSObject();
            o.put("action", action);
            inst.notifyListeners("media", o, true);
        }
    }

    @PluginMethod
    public void askNotif(PluginCall call) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notif") == PermissionState.GRANTED) {
            call.resolve(granted(true));
        } else {
            requestPermissionForAlias("notif", call, "notifDone");
        }
    }

    @PermissionCallback
    private void notifDone(PluginCall call) {
        call.resolve(granted(getPermissionState("notif") == PermissionState.GRANTED));
    }

    @PluginMethod
    public void nowPlaying(PluginCall call) {
        String t = call.getString("title", "Velo");
        String s = call.getString("sub", "");
        boolean p = Boolean.TRUE.equals(call.getBoolean("playing", true));
        try {
            if (NowPlayingService.svc != null) {
                NowPlayingService.svc.show(t, s, p);
            } else {
                Intent i = new Intent(getContext(), NowPlayingService.class);
                i.putExtra("title", t);
                i.putExtra("sub", s);
                i.putExtra("playing", p);
                ContextCompat.startForegroundService(getContext(), i);
            }
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void rename(PluginCall call) {
        Long id = idOf(call);
        String name = call.getString("name", "");
        if (id == null) {
            call.reject("Could not find this song on the phone");
            return;
        }
        if (name == null || name.isEmpty()) {
            call.reject("Type a new name first");
            return;
        }
        if (Build.VERSION.SDK_INT < 29) {
            call.reject("Renaming files needs Android 10 or newer");
            return;
        }
        doRename(call, false);
    }

    private Long idOf(PluginCall call) {
        try {
            String s = call.getString("id");
            if (s != null && !s.isEmpty()) return Long.parseLong(s.trim());
        } catch (Exception e) {
        }
        try {
            return call.getData().getLong("id");
        } catch (Exception e) {
            return null;
        }
    }

    private void doRename(PluginCall call, boolean retried) {
        long id = idOf(call);
        String name = call.getString("name");
        Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
        ContentResolver cr = getContext().getContentResolver();
        try {
            String ext = "";
            Cursor c = cr.query(uri, new String[] { MediaStore.MediaColumns.DISPLAY_NAME }, null, null, null);
            if (c != null) {
                if (c.moveToFirst()) {
                    String d = c.getString(0);
                    int k = d == null ? -1 : d.lastIndexOf('.');
                    if (k > 0) ext = d.substring(k);
                }
                c.close();
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ext);
            v.put(MediaStore.Audio.Media.TITLE, name);
            int n = cr.update(uri, v, null, null);
            if (n < 1) {
                call.reject("Could not rename this file");
                return;
            }
            String path = null;
            Cursor q = cr.query(uri, new String[] { MediaStore.Audio.Media.DATA }, null, null, null);
            if (q != null) {
                if (q.moveToFirst()) path = q.getString(0);
                q.close();
            }
            JSObject o = new JSObject();
            o.put("path", path);
            call.resolve(o);
        } catch (SecurityException se) {
            if (retried) {
                call.reject("Android did not allow renaming this file");
                return;
            }
            try {
                IntentSender sender = null;
                if (Build.VERSION.SDK_INT >= 30) {
                    sender = MediaStore.createWriteRequest(cr, java.util.Collections.singletonList(uri)).getIntentSender();
                } else if (se instanceof RecoverableSecurityException) {
                    sender = ((RecoverableSecurityException) se).getUserAction().getActionIntent().getIntentSender();
                }
                if (sender == null) {
                    call.reject("Not allowed to rename this file");
                    return;
                }
                Intent i = new Intent(ActivityResultContracts.StartIntentSenderForResult.ACTION_INTENT_SENDER_REQUEST)
                    .putExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_INTENT_SENDER_REQUEST,
                        new IntentSenderRequest.Builder(sender).build());
                startActivityForResult(call, i, "renameDone");
            } catch (Exception e2) {
                call.reject(String.valueOf(e2.getMessage()));
            }
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @ActivityCallback
    private void renameDone(PluginCall call, ActivityResult r) {
        if (call == null) return;
        if (r.getResultCode() == Activity.RESULT_OK) {
            doRename(call, true);
        } else {
            call.reject("Permission was not given");
        }
    }
}
