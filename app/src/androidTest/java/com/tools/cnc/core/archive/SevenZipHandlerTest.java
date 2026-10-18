package com.tools.cnc.core.archive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Verifies the RAR5 path end to end on a device: container sniffing, password
 * detection (entry-level and header-level encryption) and real extraction
 * through the bundled 7-Zip native engine.
 *
 * <p>Fixtures live in {@code androidTest/assets}; the encrypted ones use the
 * password {@code 123456}.</p>
 */
@RunWith(AndroidJUnit4.class)
public class SevenZipHandlerTest {

    private static final String PASSWORD = "123456";

    private Context appContext;

    @Before
    public void setUp() {
        appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @Test
    public void plainRar5IsDetectedAndExtracted() throws Exception {
        File archive = copyAsset("rar5_plain.rar");

        assertEquals(ArchiveFormat.Kind.RAR5, ArchiveFormat.probe(archive));
        assertFalse(new ArchiveManager().isEncrypted(archive));

        File outDir = newOutputDir("plain");
        Result result = decompress(archive, outDir, null);

        assertTrue("expected success, got: " + result.error, result.success);
        File extracted = new File(outDir, "testfile.txt");
        assertTrue("testfile.txt missing", extracted.isFile());
        assertTrue("testfile.txt empty", extracted.length() > 0);
    }

    @Test
    public void encryptedRar5RequiresPassword() throws Exception {
        File archive = copyAsset("rar5_enc.rar");

        assertTrue("encryption not detected", new ArchiveManager().isEncrypted(archive));

        File withoutPassword = newOutputDir("enc-nopwd");
        Result failed = decompress(archive, withoutPassword, null);
        assertFalse("extraction without password should fail", failed.success);
        assertNotNull(failed.error);
        assertTrue("error should mention password, was: " + failed.error,
                failed.error.contains("密码"));

        File outDir = newOutputDir("enc-pwd");
        Result result = decompress(archive, outDir, PASSWORD);
        assertTrue("expected success, got: " + result.error, result.success);
        assertTrue(new File(outDir, "src/a.txt").isFile());
        assertTrue(new File(outDir, "src/b.txt").isFile());
    }

    @Test
    public void encryptedHeadersRar5IsDetectedAndExtracted() throws Exception {
        File archive = copyAsset("rar5_enc_headers.rar");

        assertTrue("encrypted headers not detected",
                new ArchiveManager().isEncrypted(archive));

        File outDir = newOutputDir("ench");
        Result result = decompress(archive, outDir, PASSWORD);
        assertTrue("expected success, got: " + result.error, result.success);
        assertTrue(new File(outDir, "src/a.txt").isFile());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static final class Result {
        boolean success;
        String error;
    }

    private Result decompress(File archive, File outDir, String password) throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final Result result = new Result();
        final AtomicReference<String> output = new AtomicReference<>();

        new ArchiveManager().decompress(archive, outDir, password, new ArchiveCallback() {
            @Override
            public void onProgress(int percentage, String currentFile) {
                // Progress is exercised implicitly.
            }

            @Override
            public void onSuccess(String outputPath) {
                result.success = true;
                output.set(outputPath);
                latch.countDown();
            }

            @Override
            public void onError(String message) {
                result.error = message;
                latch.countDown();
            }
        });

        assertTrue("extraction timed out", latch.await(60, TimeUnit.SECONDS));
        if (result.success) {
            assertNotNull(output.get());
        }
        return result;
    }

    private File newOutputDir(String name) {
        File dir = new File(appContext.getCacheDir(),
                "sevenzip-test/" + name + "-" + System.currentTimeMillis());
        assertTrue(dir.mkdirs() || dir.isDirectory());
        return dir;
    }

    private File copyAsset(String assetName) throws Exception {
        File target = new File(appContext.getCacheDir(), assetName);
        try (InputStream in = InstrumentationRegistry.getInstrumentation()
                .getContext().getAssets().open(assetName);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        }
        return target;
    }
}
