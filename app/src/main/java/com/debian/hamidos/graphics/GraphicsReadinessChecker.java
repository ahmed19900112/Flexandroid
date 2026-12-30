package com.debian.hamidos.graphics;

import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.utils.Logger;
import com.debian.hamidos.utils.ShellUtils;

/**
 * Inspects real GPU/DRM device nodes and Linux graphics libraries for future Phase 2
 * native C++ Wayland desktop readiness. Never creates fake devices or claims unverified GPU accel.
 */
public class GraphicsReadinessChecker {

    private static final String TAG = "GraphicsReadiness";

    private final RootManager rootManager;
    private final StorageManager storageManager;
    private final ChrootExecutor executor;
    private final Logger logger = Logger.get();

    public GraphicsReadinessChecker(
            RootManager rootManager,
            StorageManager storageManager,
            ChrootExecutor executor
    ) {
        this.rootManager = rootManager;
        this.storageManager = storageManager;
        this.executor = executor;
    }

    public static final class GraphicsReport {
        public final boolean driPresent;
        public final boolean fbGraphicsPresent;
        public final boolean kgslPresent;
        public final boolean eglAvailable;
        public final boolean glesAvailable;
        public final boolean vulkanLoaderAvailable;
        public final boolean waylandLibAvailable;
        public final boolean dbusAvailable;
        public final String summary;

        public GraphicsReport(
                boolean driPresent,
                boolean fbGraphicsPresent,
                boolean kgslPresent,
                boolean eglAvailable,
                boolean glesAvailable,
                boolean vulkanLoaderAvailable,
                boolean waylandLibAvailable,
                boolean dbusAvailable,
                String summary
        ) {
            this.driPresent = driPresent;
            this.fbGraphicsPresent = fbGraphicsPresent;
            this.kgslPresent = kgslPresent;
            this.eglAvailable = eglAvailable;
            this.glesAvailable = glesAvailable;
            this.vulkanLoaderAvailable = vulkanLoaderAvailable;
            this.waylandLibAvailable = waylandLibAvailable;
            this.dbusAvailable = dbusAvailable;
            this.summary = summary;
        }
    }

    public GraphicsReport inspect() {
        logger.info(TAG, "Inspecting DRM/GPU device nodes and Linux Wayland/EGL/Vulkan prerequisites…");
        StringBuilder sb = new StringBuilder();

        ShellUtils.CommandResult dri = rootManager.execRoot("ls -la /dev/dri 2>&1 || true", 5_000L);
        boolean driPresent = dri.stdout.contains("renderD") || dri.stdout.contains("card");

        ShellUtils.CommandResult gfx = rootManager.execRoot("ls -la /dev/graphics 2>&1 || true", 5_000L);
        boolean gfxPresent = gfx.stdout.contains("fb");

        ShellUtils.CommandResult kgsl = rootManager.execRoot("ls -la /dev/kgsl-3d0 2>&1 || true", 5_000L);
        boolean kgslPresent = kgsl.stdout.contains("kgsl-3d0") && !kgsl.stdout.contains("No such");

        String rootfs = storageManager.getRootfsDir();
        boolean egl = checkChrootLib(rootfs, "libEGL.so");
        boolean gles = checkChrootLib(rootfs, "libGLESv2.so");
        boolean vulkan = checkChrootLib(rootfs, "libvulkan.so");
        boolean wayland = checkChrootLib(rootfs, "libwayland-client.so") || checkChrootLib(rootfs, "libwayland-server.so");
        ShellUtils.CommandResult dbusRes = executor.exec(rootfs, "command -v dbus-daemon 2>/dev/null || true", 5_000L);
        boolean dbus = !dbusRes.stdout.trim().isEmpty();

        sb.append("Host Device Nodes (read-only inspection):\n");
        sb.append("  /dev/dri       : ").append(driPresent ? "FOUND" : "NOT FOUND").append('\n');
        sb.append("  /dev/graphics  : ").append(gfxPresent ? "FOUND" : "NOT FOUND").append('\n');
        sb.append("  /dev/kgsl-3d0  : ").append(kgslPresent ? "FOUND" : "NOT FOUND").append('\n');
        sb.append('\n');
        sb.append("Debian Runtime Libraries (Phase 2 Wayland/GL):\n");
        sb.append("  EGL (libEGL)        : ").append(egl ? "PRESENT" : "MISSING").append('\n');
        sb.append("  OpenGL ES (GLESv2)  : ").append(gles ? "PRESENT" : "MISSING").append('\n');
        sb.append("  Vulkan loader       : ").append(vulkan ? "PRESENT" : "MISSING").append('\n');
        sb.append("  Wayland runtime     : ").append(wayland ? "PRESENT" : "MISSING").append('\n');
        sb.append("  D-Bus daemon        : ").append(dbus ? "PRESENT" : "MISSING").append('\n');
        sb.append('\n');
        sb.append("Hardware Acceleration Status: NOT VERIFIED (no fake GPU claims; ");
        sb.append(driPresent || kgslPresent ? "device node exists and requires Phase 2 compositor testing)." : "no DRM/KGSL render node detected).");

        logger.info(TAG, sb.toString());
        return new GraphicsReport(driPresent, gfxPresent, kgslPresent, egl, gles, vulkan, wayland, dbus, sb.toString());
    }

    private boolean checkChrootLib(String rootfs, String libPrefix) {
        ShellUtils.CommandResult res = executor.exec(
                rootfs,
                "ldconfig -p 2>/dev/null | grep -q " + ShellUtils.shellQuote(libPrefix) + " && echo YES || echo NO",
                6_000L
        );
        return res.stdout.trim().equals("YES");
    }
}
