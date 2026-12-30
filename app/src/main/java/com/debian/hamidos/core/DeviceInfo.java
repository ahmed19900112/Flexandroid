package com.debian.hamidos.core;

import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import com.debian.hamidos.utils.FileUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.Arrays;

/**
 * Provides hardware, Android OS, ABI, kernel, and memory diagnostics for the host device.
 */
public final class DeviceInfo {

    public final String manufacturer;
    public final String model;
    public final String device;
    public final String androidVersion;
    public final int sdkInt;
    public final String[] supportedAbis;
    public final String primaryAbi;
    public final boolean supportsArm64;
    public final String kernelVersion;
    public final long totalRamBytes;
    public final long availableStorageBytes;
    public final long totalStorageBytes;

    public DeviceInfo(
            String manufacturer,
            String model,
            String device,
            String androidVersion,
            int sdkInt,
            String[] supportedAbis,
            String kernelVersion,
            long totalRamBytes,
            long availableStorageBytes,
            long totalStorageBytes
    ) {
        this.manufacturer = manufacturer;
        this.model = model;
        this.device = device;
        this.androidVersion = androidVersion;
        this.sdkInt = sdkInt;
        this.supportedAbis = supportedAbis == null ? new String[0] : supportedAbis;
        this.primaryAbi = this.supportedAbis.length > 0 ? this.supportedAbis[0] : "unknown";
        boolean arm64 = false;
        for (String abi : this.supportedAbis) {
            if ("arm64-v8a".equalsIgnoreCase(abi)) {
                arm64 = true;
                break;
            }
        }
        this.supportsArm64 = arm64;
        this.kernelVersion = kernelVersion;
        this.totalRamBytes = totalRamBytes;
        this.availableStorageBytes = availableStorageBytes;
        this.totalStorageBytes = totalStorageBytes;
    }

    public static DeviceInfo collect() {
        long avail = -1L;
        long total = -1L;
        try {
            StatFs statFs = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            avail = statFs.getAvailableBytes();
            total = statFs.getTotalBytes();
        } catch (IllegalArgumentException ignored) {
        }
        return new DeviceInfo(
                Build.MANUFACTURER,
                Build.MODEL,
                Build.DEVICE,
                Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT,
                Build.SUPPORTED_ABIS,
                readKernelRelease(),
                readTotalRamBytes(),
                avail,
                total
        );
    }

    public String summary() {
        return manufacturer + " " + model
                + " | Android " + androidVersion + " (API " + sdkInt + ")"
                + " | ABIs: " + Arrays.toString(supportedAbis)
                + " | RAM: " + FileUtils.formatBytes(totalRamBytes)
                + " | Free: " + FileUtils.formatBytes(availableStorageBytes);
    }

    private static String readKernelRelease() {
        String ver = System.getProperty("os.version");
        return ver == null ? "unknown" : ver;
    }

    private static long readTotalRamBytes() {
        File meminfo = new File("/proc/meminfo");
        if (!meminfo.canRead()) return -1L;
        try (BufferedReader br = new BufferedReader(new FileReader(meminfo))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        return Long.parseLong(parts[1]) * 1024L;
                    }
                }
            }
        } catch (IOException | NumberFormatException ignored) {
        }
        return -1L;
    }
}
