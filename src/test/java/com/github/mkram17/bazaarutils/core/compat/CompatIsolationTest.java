package com.github.mkram17.bazaarutils.core.compat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("CompatIsolationTest")
class CompatIsolationTest {
    private static final String COMPAT_PREFIX = "com/github/mkram17/bazaarutils/compat/";
    private static final String SKYBLOCKER_COMPAT_PREFIX = COMPAT_PREFIX + "skyblocker/";
    private static final String SKYBLOCKER_DEP_PREFIX = "de/hysky/skyblocker/";

    @Test
    void enforcesBytecodeIsolationForOptionalModCompatPackages() throws IOException, URISyntaxException {
        Path classesRoot = Path.of(BazaarUtils.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertTrue(Files.isDirectory(classesRoot), "Expected compiled main classes directory at " + classesRoot);

        int scannedCount = 0;
        boolean sawSkyblockerCompat = false;
        List<String> violations = new ArrayList<>();

        ClassFile classFile = ClassFile.of();
        try (Stream<Path> paths = Files.walk(classesRoot)) {
            List<Path> classFiles = paths.filter(path -> path.toString().endsWith(".class")).toList();
            for (Path path : classFiles) {
                String relative = classesRoot.relativize(path).toString().replace('\\', '/');
                String ownerInternalName = relative.substring(0, relative.length() - ".class".length());
                scannedCount++;

                if (ownerInternalName.equals(SKYBLOCKER_COMPAT_PREFIX + "SkyblockerQuickNavCompat")) {
                    sawSkyblockerCompat = true;
                }

                ClassModel model = classFile.parse(Files.readAllBytes(path));
                for (PoolEntry poolEntry : model.constantPool()) {
                    if (!(poolEntry instanceof ClassEntry classEntry)) {
                        continue;
                    }

                    String referenced = classEntry.asInternalName();
                    if (referenced.startsWith(SKYBLOCKER_DEP_PREFIX)
                            && !ownerInternalName.startsWith(SKYBLOCKER_COMPAT_PREFIX)) {
                        violations.add(ownerInternalName + " references Skyblocker class " + referenced);
                    }

                    if (referenced.startsWith(COMPAT_PREFIX)
                            && !ownerInternalName.startsWith(COMPAT_PREFIX)) {
                        violations.add(ownerInternalName + " directly references compat class " + referenced);
                    }
                }
            }
        }

        assertTrue(scannedCount > 0, "Expected to scan at least one compiled class under " + classesRoot);
        assertTrue(sawSkyblockerCompat, "Expected to scan SkyblockerQuickNavCompat under " + classesRoot);
        assertTrue(violations.isEmpty(), () -> "Compat isolation violations:\n" + String.join("\n", violations));
    }
}
