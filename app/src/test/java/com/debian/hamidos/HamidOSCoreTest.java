package com.debian.hamidos;

import com.debian.hamidos.chroot.MountRecord;
import com.debian.hamidos.core.RootChecker;
import com.debian.hamidos.core.SystemCapabilities;
import com.debian.hamidos.debian.RootfsVerifier;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.ShellUtils;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Local JVM unit tests for HamidOS Phase 1 security invariants, quoting, archive safety,
 * checksum verification, SELinux/arch parsing, and mount ledger serialization.
 */
public class HamidOSCoreTest {

    @Test
    public void shellQuote_escapesSingleQuotesAndInjection() {
        assertEquals("'hello world'", ShellUtils.shellQuote("hello world"));
        assertEquals("'it'\"'\"'s; rm -rf /'", ShellUtils.shellQuote("it's; rm -rf /"));
        assertEquals("''", ShellUtils.shellQuote(null));
    }

    @Test
    public void parseUidFromIdOutput_extractsStrictUid() {
        assertEquals(0, ShellUtils.parseUidFromIdOutput("uid=0(root) gid=0(root) groups=0(root) context=u:r:magisk:s0"));
        assertEquals(10245, ShellUtils.parseUidFromIdOutput("uid=10245(u0_a245) gid=10245(u0_a245)"));
        assertEquals(-1, ShellUtils.parseUidFromIdOutput("permission denied"));
        assertEquals(-1, ShellUtils.parseUidFromIdOutput(""));
    }

    @Test
    public void buildChrootShellCommand_usesEnvCleanAndQuotedArgs() {
        String cmd = ShellUtils.buildChrootShellCommand(
                "/data/local/hamidos/debian",
                "HOME=/root",
                "echo HAMIDOS_CHROOT_OK"
        );
        assertTrue(cmd.startsWith("chroot '/data/local/hamidos/debian' /usr/bin/env -i HOME=/root /bin/bash -c "));
        assertTrue(cmd.contains("'echo HAMIDOS_CHROOT_OK'"));
    }

    @Test
    public void archiveEntrySafety_blocksTraversalAndAbsolutePaths() {
        assertTrue(FileUtils.isSafeArchiveEntry("usr/bin/bash"));
        assertTrue(FileUtils.isSafeArchiveEntry("./etc/os-release"));
        assertTrue(FileUtils.isSafeArchiveEntry("var/cache/../lib/dpkg"));
        assertFalse(FileUtils.isSafeArchiveEntry("../etc/passwd"));
        assertFalse(FileUtils.isSafeArchiveEntry("usr/../../etc/passwd"));
        assertFalse(FileUtils.isSafeArchiveEntry("/etc/shadow"));
        assertFalse(FileUtils.isSafeArchiveEntry("bin/bad\0name"));
    }

    @Test
    public void resolveSafeChild_throwsOnTraversal() throws IOException {
        File base = Files.createTempDirectory("hamidos-test").toFile();
        try {
            File safe = FileUtils.resolveSafeChild(base, "etc/hostname");
            assertTrue(safe.getCanonicalPath().startsWith(base.getCanonicalPath()));
            boolean threw = false;
            try {
                FileUtils.resolveSafeChild(base, "../../etc/passwd");
            } catch (IOException expected) {
                threw = true;
            }
            assertTrue("Expected path traversal to throw IOException", threw);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            base.delete();
        }
    }

    @Test
    public void sha256Checksum_matchesExpectedDigest() throws Exception {
        File temp = File.createTempFile("hamidos-sha", ".bin");
        try {
            try (FileOutputStream fos = new FileOutputStream(temp)) {
                fos.write("HAMIDOS".getBytes(StandardCharsets.UTF_8));
            }
            String digest = FileUtils.computeDigestHex(temp, "SHA-256");
            assertEquals(64, digest.length());
            String manifest = digest + "  rootfs.tar.xz\n"
                    + "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  other.tar\n";
            assertEquals(digest, RootfsVerifier.parseExpectedSha256(manifest, "rootfs.tar.xz"));
            assertNull(RootfsVerifier.parseExpectedSha256(manifest, "missing.tar.xz"));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    @Test
    public void selinuxAndArchParsers_handleExpectedValues() {
        assertEquals(SystemCapabilities.SelinuxMode.ENFORCING, RootChecker.parseSelinux("Enforcing"));
        assertEquals(SystemCapabilities.SelinuxMode.PERMISSIVE, RootChecker.parseSelinux("Permissive\n"));
        assertEquals(SystemCapabilities.SelinuxMode.DISABLED, RootChecker.parseSelinux("Disabled"));
        assertEquals(SystemCapabilities.SelinuxMode.UNKNOWN, RootChecker.parseSelinux(""));

        assertTrue(RootChecker.isArm64Arch("aarch64"));
        assertTrue(RootChecker.isArm64Arch("arm64-v8a"));
        assertFalse(RootChecker.isArm64Arch("x86_64"));
        assertFalse(RootChecker.isArm64Arch("armv7l"));
    }

    @Test
    public void mountRecord_roundTripsSerialization() {
        MountRecord original = new MountRecord(
                "/data/local/hamidos/debian/proc",
                "proc",
                "proc",
                "nosuid,nodev,noexec",
                "hamidos-phase1",
                1700000000000L
        );
        MountRecord parsed = MountRecord.deserialize(original.serialize());
        assertNotNull(parsed);
        assertEquals(original.targetPath, parsed.targetPath);
        assertEquals(original.source, parsed.source);
        assertEquals(original.fsType, parsed.fsType);
        assertEquals(original.options, parsed.options);
        assertEquals(original.ownerToken, parsed.ownerToken);
        assertEquals(original.mountedAtMs, parsed.mountedAtMs);
    }
}
