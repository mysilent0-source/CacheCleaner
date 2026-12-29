package com.rayan.cachecleaner;

import android.os.RemoteException;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Runs inside Shizuku's shell-identity UserService process. */
public final class CacheCleanerUserService extends ICacheCleanerService.Stub {

    public CacheCleanerUserService() { }

    @Override
    public int getUid() {
        return android.os.Process.myUid();
    }

    @Override
    public String trimCaches(long desiredFreeBytes) throws RemoteException {
        if (desiredFreeBytes <= 0L) {
            throw new RemoteException("Invalid free-space target");
        }
        java.lang.Process process = null;
        try {
            // Android's Package Manager removes eligible app caches in LRU order
            // until the requested amount of free internal storage is reached.
            process = new ProcessBuilder(
                    "/system/bin/pm",
                    "trim-caches",
                    Long.toString(desiredFreeBytes),
                    "internal")
                    .redirectErrorStream(true)
                    .start();

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
            }
            int exitCode = process.waitFor();
            String text = new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
            return "exit=" + exitCode + (text.isEmpty() ? "" : "\n" + text);
        } catch (Exception e) {
            if (process != null) process.destroy();
            throw new RemoteException("pm trim-caches failed: " + e.getClass().getSimpleName()
                    + ": " + e.getMessage());
        }
    }
}
