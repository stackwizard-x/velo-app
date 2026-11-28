package com.velo.player;

import android.Manifest;
import android.content.ContentValues;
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
        @Permission(alias = "storage", strings = { Manifest.permission.READ_EXTERNAL_STORAGE })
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
}
