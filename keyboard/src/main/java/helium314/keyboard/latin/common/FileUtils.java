/*
 * Copyright (C) 2013 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin.common;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;

import helium314.keyboard.latin.utils.ExecutorUtils;

/**
 * A simple class to help with removing directories recursively.
 */
public class FileUtils {

    public static boolean deleteRecursively(final File path) {
        if (path.isDirectory()) {
            final File[] files = path.listFiles();
            if (files != null) {
                for (final File child : files) {
                    deleteRecursively(child);
                }
            }
        }
        return path.delete();
    }

    public static boolean deleteFilteredFiles(final File dir, final FilenameFilter fileNameFilter) {
        if (!dir.isDirectory()) {
            return false;
        }
        final File[] files = dir.listFiles(fileNameFilter);
        if (files == null) {
            return false;
        }
        boolean hasDeletedAllFiles = true;
        for (final File file : files) {
            if (!deleteRecursively(file)) {
                hasDeletedAllFiles = false;
            }
        }
        return hasDeletedAllFiles;
    }

    /**
     *  copy data to file on different thread to avoid NetworkOnMainThreadException
     *  still effectively blocking, as we only use small files which are mostly stored locally
     */
    public static void copyContentUriToNewFile(final Uri uri, final Context context, final File outfile) throws IOException {
        copyContentUriToNewFile(uri, context, outfile, Long.MAX_VALUE);
    }

    /**
     * Copies a content URI stream to [outfile] on a background thread while enforcing [maxBytes]
     * during streaming so untrusted or missing OpenableColumns.SIZE metadata cannot bypass the cap.
     */
    public static void copyContentUriToNewFile(final Uri uri, final Context context, final File outfile, final long maxBytes) throws IOException {
        final boolean[] allOk = new boolean[] { true };
        final CountDownLatch wait = new CountDownLatch(1);
        ExecutorUtils.getBackgroundExecutor(ExecutorUtils.KEYBOARD).execute(() -> {
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    allOk[0] = false;
                    return;
                }
                copyStreamToNewFile(in, outfile, maxBytes);
            } catch (IOException | SecurityException e) {
                outfile.delete();
                allOk[0] = false;
            } finally {
                wait.countDown();
            }
        });
        try {
            wait.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            outfile.delete();
            allOk[0] = false;
        }
        if (!allOk[0]) {
            outfile.delete();
            throw new IOException("could not copy from uri");
        }
    }

    public static void copyStreamToNewFile(final InputStream in, final File outfile) throws IOException {
        copyStreamToNewFile(in, outfile, Long.MAX_VALUE);
    }

    public static void copyStreamToNewFile(final InputStream in, final File outfile, final long maxBytes) throws IOException {
        if (in == null) {
            throw new IOException("input stream is null");
        }
        File parentFile = outfile.getParentFile();
        if (parentFile == null || (!parentFile.exists() && !parentFile.mkdirs())) {
            throw new IOException("could not create parent folder");
        }
        try (FileOutputStream out = new FileOutputStream(outfile)) {
            copyStreamToOtherStream(in, out, maxBytes);
        } catch (IOException e) {
            outfile.delete();
            throw e;
        }
    }

    public static void copyStreamToOtherStream(final InputStream in, final OutputStream out) throws IOException {
        copyStreamToOtherStream(in, out, Long.MAX_VALUE);
    }

    public static void copyStreamToOtherStream(final InputStream in, final OutputStream out, final long maxBytes) throws IOException {
        byte[] buf = new byte[8192];
        int len;
        long total = 0L;
        while ((len = in.read(buf)) > 0) {
            total += len;
            if (maxBytes > 0L && total > maxBytes) {
                throw new IOException("stream exceeds maximum allowed size");
            }
            out.write(buf, 0, len);
        }
        out.flush();
    }

}
