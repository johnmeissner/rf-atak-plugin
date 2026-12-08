// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
package me.radiomesh.rfdl.takx;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

import me.radiomesh.rfdl.codec.Codec2;

/**
 * Loads rfdlcodec2 (Codec2 and its JNI binding) from inside the plugin jar: natives/&lt;os&gt;-&lt;arch&gt;/, copied to a
 * temporary file once, since a library can't be loaded from inside a jar.
 */
final class NativeLoader {
    private NativeLoader() {}

    static String platform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String a = arch.equals("amd64") || arch.equals("x86_64") ? "x86_64" : arch.equals("aarch64") ? "aarch64" : arch;
        return (os.startsWith("windows") ? "windows" : os.startsWith("linux") ? "linux" : os) + "-" + a;
    }

    static void install() {
        Codec2.setLoader(() -> {
            String lib = platform().startsWith("windows") ? "rfdlcodec2.dll" : "librfdlcodec2.so";
            String res = "/natives/" + platform() + "/" + lib;
            try (InputStream in = NativeLoader.class.getResourceAsStream(res)) {
                if (in == null) {
                    System.loadLibrary("rfdlcodec2");   // installed beside TAKX some other way
                    return true;
                }
                File dir = Files.createTempDirectory("rfdl-native").toFile();
                File f = new File(dir, lib);
                Files.copy(in, f.toPath(), StandardCopyOption.REPLACE_EXISTING);
                f.deleteOnExit();
                dir.deleteOnExit();
                System.load(f.getAbsolutePath());
                return true;
            }
        });
    }
}
