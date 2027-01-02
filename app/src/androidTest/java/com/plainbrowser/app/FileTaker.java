package com.plainbrowser.app;

import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import java.io.InputStream;
import java.io.OutputStream;

/** Another app that gets a file (`FilesForOtherAppsTest`), and says what it may do with it. In Java: its process has no Kotlin. */
public final class FileTaker extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent got = getIntent();
        Uri file = Intent.ACTION_SEND.equals(got.getAction()) ? got.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class) : got.getData();
        long number = ContentUris.parseId(file);
        StringBuilder others = new StringBuilder();
        for (long next = Math.max(1, number - 30); next < number + 30; next++) {
            if (next != number && read(ContentUris.withAppendedId(Uri.parse(file.toString().substring(0, file.toString().lastIndexOf('/'))), next)) != null) others.append(next).append(' ');
        }
        String own = getPackageName();
        sendBroadcast(new Intent("com.plainbrowser.TAKEN").setPackage(own.substring(0, own.length() - ".test".length()))
            .putExtra("number", number).putExtra("text", read(file)).putExtra("writes", writes(file)).putExtra("others", others.toString()));
        finish();
    }

    private String read(Uri file) {
        try (InputStream from = getContentResolver().openInputStream(file)) {
            return new String(from.readAllBytes());
        } catch (Exception refused) {
            return null;
        }
    }

    private boolean writes(Uri file) {
        try (OutputStream to = getContentResolver().openOutputStream(file, "wa")) {
            to.write('!');
            return true;
        } catch (Exception refused) {
            return false;
        }
    }
}
