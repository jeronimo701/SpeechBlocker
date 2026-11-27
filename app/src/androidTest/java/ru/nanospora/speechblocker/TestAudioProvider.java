package ru.nanospora.speechblocker;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Lives in the separate test APK process, which does not inherit the target's Kotlin runtime. */
public class TestAudioProvider extends ContentProvider {
    private int opens = 0;
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "audio/wav"; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        MatrixCursor c = new MatrixCursor(new String[]{"opens"}); c.addRow(new Object[]{opens}); return c;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        opens++;
        File file = new File(getContext().getCacheDir(), "test-tone.wav");
        if (!file.exists()) {
            int size = 48000 * 2;
            ByteBuffer b = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
            b.put("RIFF".getBytes(StandardCharsets.US_ASCII)); b.putInt(36 + size);
            b.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
            b.putInt(16); b.putShort((short)1); b.putShort((short)1); b.putInt(48000); b.putInt(96000); b.putShort((short)2); b.putShort((short)16);
            b.put("data".getBytes(StandardCharsets.US_ASCII)); b.putInt(size);
            for (int i = 0; i < 48000; i++) b.putShort((short)(Math.sin(2 * Math.PI * 220 * i / 48000) * 1000));
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(b.array()); }
            catch (IOException e) { throw new FileNotFoundException(e.getMessage()); }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
