package com.debian.hamidos;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.debian.hamidos.browser.GoogleChromeInstaller;
import com.debian.hamidos.browser.GoogleChromeManager;
import com.debian.hamidos.chroot.ChrootExecutor;
import com.debian.hamidos.chroot.ChrootManager;
import com.debian.hamidos.chroot.LinuxShell;
import com.debian.hamidos.chroot.MountManager;
import com.debian.hamidos.core.DeviceInfo;
import com.debian.hamidos.core.RootManager;
import com.debian.hamidos.core.SystemCapabilities;
import com.debian.hamidos.debian.DebianInstaller;
import com.debian.hamidos.graphics.GraphicsReadinessChecker;
import com.debian.hamidos.process.LinuxCommandExecutor;
import com.debian.hamidos.process.LinuxProcessManager;
import com.debian.hamidos.storage.StorageManager;
import com.debian.hamidos.testing.SystemTestRunner;
import com.debian.hamidos.utils.FileUtils;
import com.debian.hamidos.utils.Logger;
import com.example.R;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HamidOS Phase 1 — Native Java Systems Management Interface.
 * Coordinates rooted Debian ARM64 CHROOT installation, mounting, execution,
 * official Google Chrome ARM64 setup, graphical readiness checks, and Tests A–E.
 */
public class MainActivity extends Activity {

    private static final String TAG = "MainActivity";

    // Architecture managers
    private StorageManager storageManager;
    private RootManager rootManager;
    private MountManager mountManager;
    private ChrootExecutor chrootExecutor;
    private LinuxProcessManager processManager;
    private ChrootManager chrootManager;
    private LinuxCommandExecutor commandExecutor;
    private DebianInstaller debianInstaller;
    private GoogleChromeInstaller chromeInstaller;
    private GoogleChromeManager chromeManager;
    private GraphicsReadinessChecker graphicsChecker;
    private SystemTestRunner testRunner;
    private final Logger logger = Logger.get();

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean operationRunning = false;

    // UI references
    private TextView tvStatusRoot, tvDetailRoot;
    private TextView tvStatusArch, tvDetailArch;
    private TextView tvStatusDebian, tvDetailDebian;
    private TextView tvStatusMounts, tvDetailMounts;
    private TextView tvStatusChroot, tvDetailChroot;
    private TextView tvStatusChrome, tvDetailChrome;
    private TextView tvStatusStorage, tvDetailStorage;
    private TextView tvStatusSelinux, tvDetailSelinux;
    private TextView tvProgressStage, tvProgressPercent, tvConsoleOutput;
    private ProgressBar pbSpinner, pbHorizontal;

    private Button btnCheckRoot, btnInstallDebian, btnMountFs, btnStartChroot, btnStopChroot;
    private Button btnInstallChrome, btnVerifyChrome, btnOpenShell, btnViewLogs, btnCheckGpu, btnRunTests;
    private ImageButton btnRefresh;

    private final Logger.Listener logListener = entry -> runOnUiThread(this::refreshConsolePreview);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);

        initEdgeToEdgeInsets();
        initManagers();
        bindViews();
        wireActions();

        logger.addListener(logListener);
        populateDeviceBaseline();
        logger.info(TAG, "HamidOS Phase 1 ready. Device: " + DeviceInfo.collect().summary());
        refreshConsolePreview();
    }

    @Override
    protected void onDestroy() {
        logger.removeListener(logListener);
        worker.shutdownNow();
        super.onDestroy();
    }

    private void initEdgeToEdgeInsets() {
        View rootContainer = findViewById(R.id.root_container);
        final int baseLeft = rootContainer.getPaddingLeft();
        final int baseTop = rootContainer.getPaddingTop();
        final int baseRight = rootContainer.getPaddingRight();
        final int baseBottom = rootContainer.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer, (v, insets) -> {
            Insets sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(
                    baseLeft + sysBars.left,
                    baseTop + sysBars.top,
                    baseRight + sysBars.right,
                    baseBottom + sysBars.bottom
            );
            return insets;
        });
    }

    private void initManagers() {
        logger.init(getApplicationContext());
        storageManager = new StorageManager(this);
        rootManager = new RootManager(storageManager);
        mountManager = new MountManager(rootManager, storageManager);
        chrootExecutor = new ChrootExecutor(rootManager);
        processManager = new LinuxProcessManager(rootManager);
        chrootManager = new ChrootManager(rootManager, storageManager, mountManager, chrootExecutor, processManager);
        commandExecutor = new LinuxCommandExecutor(chrootExecutor, storageManager);
        debianInstaller = new DebianInstaller(rootManager, storageManager, chrootManager, chrootExecutor);
        chromeInstaller = new GoogleChromeInstaller(rootManager, storageManager, chrootExecutor);
        chromeManager = new GoogleChromeManager(rootManager, storageManager, chrootExecutor);
        graphicsChecker = new GraphicsReadinessChecker(rootManager, storageManager, chrootExecutor);
        testRunner = new SystemTestRunner(
                rootManager, storageManager, debianInstaller,
                chrootManager, chrootExecutor, chromeManager, graphicsChecker
        );
    }

    private void bindViews() {
        tvStatusRoot = findViewById(R.id.tv_status_root);
        tvDetailRoot = findViewById(R.id.tv_detail_root);
        tvStatusArch = findViewById(R.id.tv_status_arch);
        tvDetailArch = findViewById(R.id.tv_detail_arch);
        tvStatusDebian = findViewById(R.id.tv_status_debian);
        tvDetailDebian = findViewById(R.id.tv_detail_debian);
        tvStatusMounts = findViewById(R.id.tv_status_mounts);
        tvDetailMounts = findViewById(R.id.tv_detail_mounts);
        tvStatusChroot = findViewById(R.id.tv_status_chroot);
        tvDetailChroot = findViewById(R.id.tv_detail_chroot);
        tvStatusChrome = findViewById(R.id.tv_status_chrome);
        tvDetailChrome = findViewById(R.id.tv_detail_chrome);
        tvStatusStorage = findViewById(R.id.tv_status_storage);
        tvDetailStorage = findViewById(R.id.tv_detail_storage);
        tvStatusSelinux = findViewById(R.id.tv_status_selinux);
        tvDetailSelinux = findViewById(R.id.tv_detail_selinux);

        tvProgressStage = findViewById(R.id.tv_progress_stage);
        tvProgressPercent = findViewById(R.id.tv_progress_percent);
        tvConsoleOutput = findViewById(R.id.tv_console_output);
        pbSpinner = findViewById(R.id.pb_spinner);
        pbHorizontal = findViewById(R.id.pb_horizontal);

        btnRefresh = findViewById(R.id.btn_refresh);
        btnCheckRoot = findViewById(R.id.btn_check_root);
        btnInstallDebian = findViewById(R.id.btn_install_debian);
        btnMountFs = findViewById(R.id.btn_mount_fs);
        btnStartChroot = findViewById(R.id.btn_start_chroot);
        btnStopChroot = findViewById(R.id.btn_stop_chroot);
        btnInstallChrome = findViewById(R.id.btn_install_chrome);
        btnVerifyChrome = findViewById(R.id.btn_verify_chrome);
        btnOpenShell = findViewById(R.id.btn_open_shell);
        btnViewLogs = findViewById(R.id.btn_view_logs);
        btnCheckGpu = findViewById(R.id.btn_check_gpu);
        btnRunTests = findViewById(R.id.btn_run_tests);
    }

    private void wireActions() {
        btnRefresh.setOnClickListener(v -> runRootCheck());
        btnCheckRoot.setOnClickListener(v -> runRootCheck());
        btnInstallDebian.setOnClickListener(v -> runInstallDebian());
        btnMountFs.setOnClickListener(v -> runMountFilesystems());
        btnStartChroot.setOnClickListener(v -> runStartChroot());
        btnStopChroot.setOnClickListener(v -> runStopChroot());
        btnInstallChrome.setOnClickListener(v -> runInstallChrome());
        btnVerifyChrome.setOnClickListener(v -> runVerifyChrome());
        btnOpenShell.setOnClickListener(v -> openInteractiveShellDialog());
        btnViewLogs.setOnClickListener(v -> showTextViewerDialog(
                getString(R.string.logs_title),
                logger.exportText().isEmpty() ? "No logs recorded yet." : logger.exportText(),
                true
        ));
        btnCheckGpu.setOnClickListener(v -> runGpuReadinessCheck());
        btnRunTests.setOnClickListener(v -> runValidationSuite());
    }

    private void populateDeviceBaseline() {
        DeviceInfo info = DeviceInfo.collect();
        tvStatusArch.setText(info.primaryAbi);
        tvStatusArch.setTextColor(color(info.supportsArm64 ? R.color.status_ok : R.color.status_warn));
        tvDetailArch.setText(info.supportsArm64 ? "ARM64 compatible" : "Non-ARM64 host");

        tvStatusStorage.setText(FileUtils.formatBytes(info.availableStorageBytes) + " free");
        tvStatusStorage.setTextColor(color(storageManager.hasSufficientSpace() ? R.color.status_ok : R.color.status_warn));
        tvDetailStorage.setText("Total: " + FileUtils.formatBytes(info.totalStorageBytes));
        tvDetailChroot.setText(storageManager.getRootfsDir());
    }

    private void runRootCheck() {
        runTask("Checking root, SELinux, mount & chroot…", () -> {
            setProgress(25, "Running id, which su, su -c id, getenforce, uname -m, mount, df -h…");
            SystemCapabilities caps = rootManager.checkRoot();

            boolean debInstalled = caps.rootGranted && debianInstaller.isDebianInstalled();
            String osPretty = debInstalled ? debianInstaller.getInstalledOsSummary() : "";
            boolean mounted = caps.rootGranted && chrootManager.areCoreMountsActive();
            int procCount = (caps.rootGranted && mounted) ? processManager.countChrootProcesses(storageManager.getRootfsDir()) : 0;
            String debUsage = caps.rootGranted ? storageManager.queryDebianUsageFormatted(caps.suBinaryPath) : "--";

            runOnUiThread(() -> {
                applyCapabilitiesToUi(caps, debInstalled, osPretty, mounted, procCount, debUsage);
                setProgress(100, caps.rootGranted ? "Root & system check complete." : "Root unavailable.");
                if (!caps.rootGranted) {
                    showTextViewerDialog("Root Access Required", getString(R.string.error_no_root_message) + "\n\n" + caps.diagnosticMessage, false);
                }
            });
        });
    }

    private void applyCapabilitiesToUi(
            SystemCapabilities caps,
            boolean debInstalled,
            String osPretty,
            boolean mounted,
            int procCount,
            String debUsage
    ) {
        if (caps.rootGranted && caps.effectiveUid == 0) {
            tvStatusRoot.setText(R.string.status_granted);
            tvStatusRoot.setTextColor(color(R.color.status_ok));
            tvDetailRoot.setText(caps.rootManagerName + " · " + caps.suBinaryPath);
        } else {
            tvStatusRoot.setText(R.string.status_denied);
            tvStatusRoot.setTextColor(color(R.color.status_error));
            tvDetailRoot.setText(caps.suBinaryFound ? "UID=" + caps.effectiveUid + " (denied)" : "No su binary");
        }

        tvStatusArch.setText(caps.kernelArch);
        tvStatusArch.setTextColor(color(caps.isArm64 ? R.color.status_ok : R.color.status_warn));
        tvDetailArch.setText(caps.isArm64 ? "aarch64 / arm64-v8a OK" : "ARM64 required for Debian");

        tvStatusSelinux.setText(caps.selinuxMode.name());
        tvStatusSelinux.setTextColor(color(
                caps.selinuxMode == SystemCapabilities.SelinuxMode.ENFORCING ? R.color.status_warn :
                        caps.selinuxMode == SystemCapabilities.SelinuxMode.UNKNOWN ? R.color.text_secondary : R.color.status_ok
        ));
        tvDetailSelinux.setText(caps.mountPermitted ? "mount OK · chroot " + (caps.chrootPermitted ? "OK" : "restricted") : "Check policy");

        tvStatusDebian.setText(debInstalled ? R.string.status_installed : R.string.status_not_installed);
        tvStatusDebian.setTextColor(color(debInstalled ? R.color.status_ok : R.color.text_secondary));
        tvDetailDebian.setText(debInstalled && !osPretty.isEmpty() ? osPretty : "Debian 13 Trixie ARM64");

        tvStatusMounts.setText(mounted ? R.string.status_mounted : R.string.status_unmounted);
        tvStatusMounts.setTextColor(color(mounted ? R.color.status_ok : R.color.text_secondary));
        tvDetailMounts.setText(mounted ? "Core mounts verified" : "/dev /proc /sys /run");

        boolean running = chrootManager.isRunning() || (mounted && procCount > 0);
        tvStatusChroot.setText(running ? R.string.status_running : R.string.status_stopped);
        tvStatusChroot.setTextColor(color(running ? R.color.accent_cyan : R.color.text_secondary));
        tvDetailChroot.setText(running ? procCount + " active PID(s)" : storageManager.getRootfsDir());

        tvStatusStorage.setText(FileUtils.formatBytes(caps.availableStorageBytes) + " free");
        tvDetailStorage.setText("Debian: " + debUsage);
    }

    private void runInstallDebian() {
        runTask("Installing Debian 13 (Trixie) ARM64…", () -> {
            boolean ok = debianInstaller.install((pct, stage) -> runOnUiThread(() -> setProgress(pct, stage)));
            runOnUiThread(() -> {
                tvStatusDebian.setText(ok ? R.string.status_installed : R.string.status_warning);
                tvStatusDebian.setTextColor(color(ok ? R.color.status_ok : R.color.status_error));
                if (ok) {
                    tvStatusMounts.setText(R.string.status_mounted);
                    tvStatusMounts.setTextColor(color(R.color.status_ok));
                    Toast.makeText(this, "Debian ARM64 installed & verified", Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "Debian install incomplete — see Logs", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void runMountFilesystems() {
        runTask("Mounting selective CHROOT filesystems…", () -> {
            setProgress(40, "Mounting /dev, /dev/pts, /dev/shm, /proc, /sys, /run…");
            boolean ok = chrootManager.mountAll();
            runOnUiThread(() -> {
                tvStatusMounts.setText(ok ? R.string.status_mounted : R.string.status_warning);
                tvStatusMounts.setTextColor(color(ok ? R.color.status_ok : R.color.status_error));
                setProgress(ok ? 100 : 0, ok ? "All core mounts verified." : "Mount failed — check SELinux & root.");
            });
        });
    }

    private void runStartChroot() {
        runTask("Starting real Debian CHROOT…", () -> {
            setProgress(50, "Verifying mounts and entering chroot /bin/bash…");
            boolean ok = chrootManager.startChroot();
            runOnUiThread(() -> {
                tvStatusChroot.setText(ok ? R.string.status_running : R.string.status_stopped);
                tvStatusChroot.setTextColor(color(ok ? R.color.accent_cyan : R.color.status_error));
                if (ok) {
                    tvStatusMounts.setText(R.string.status_mounted);
                    tvStatusMounts.setTextColor(color(R.color.status_ok));
                }
                setProgress(ok ? 100 : 0, ok ? "CHROOT running (HAMIDOS_CHROOT_OK)." : "Failed starting CHROOT.");
            });
        });
    }

    private void runStopChroot() {
        runTask("Stopping CHROOT safely…", () -> {
            setProgress(45, "Stopping CHROOT PIDs and unmounting in reverse order…");
            boolean ok = chrootManager.stopChroot();
            runOnUiThread(() -> {
                tvStatusChroot.setText(R.string.status_stopped);
                tvStatusChroot.setTextColor(color(R.color.text_secondary));
                tvStatusMounts.setText(ok ? R.string.status_unmounted : R.string.status_warning);
                tvStatusMounts.setTextColor(color(ok ? R.color.text_secondary : R.color.status_warn));
                setProgress(ok ? 100 : 0, ok ? "Stopped cleanly. RootFS preserved." : "Some mounts remained busy.");
            });
        });
    }

    private void runInstallChrome() {
        runTask("Installing official Google Chrome ARM64…", () -> {
            boolean ok = chromeInstaller.installOfficialChromeArm64((pct, stage) -> runOnUiThread(() -> setProgress(pct, stage)));
            runOnUiThread(() -> {
                tvStatusChrome.setText(ok ? R.string.status_installed : R.string.status_warning);
                tvStatusChrome.setTextColor(color(ok ? R.color.status_ok : R.color.status_error));
                Toast.makeText(this, ok ? "Google Chrome ARM64 installed" : "Chrome install failed — see Logs", Toast.LENGTH_LONG).show();
            });
        });
    }

    private void runVerifyChrome() {
        runTask("Verifying Google Chrome ARM64 & sandbox…", () -> {
            setProgress(50, "Running dpkg, file, ldd, and sandbox audit…");
            GoogleChromeManager.ChromeStatus status = chromeManager.verifyChrome();
            runOnUiThread(() -> {
                if (status.installed) {
                    tvStatusChrome.setText(status.missingLibraries.isEmpty() ? R.string.status_verified : R.string.status_warning);
                    tvStatusChrome.setTextColor(color(status.missingLibraries.isEmpty() ? R.color.status_ok : R.color.status_warn));
                    tvDetailChrome.setText("v" + status.version + " · " + status.missingLibraries.size() + " missing libs");
                } else {
                    tvStatusChrome.setText(R.string.status_not_installed);
                    tvStatusChrome.setTextColor(color(R.color.text_secondary));
                }
                setProgress(100, "Chrome verification complete.");
                showTextViewerDialog("Google Chrome ARM64 Report", status.fullReport, false);
            });
        });
    }

    private void runGpuReadinessCheck() {
        runTask("Inspecting DRM/GPU & Wayland libraries…", () -> {
            setProgress(50, "Scanning /dev/dri, /dev/graphics, /dev/kgsl-3d0 & runtime libs…");
            GraphicsReadinessChecker.GraphicsReport report = graphicsChecker.inspect();
            runOnUiThread(() -> {
                setProgress(100, "Graphical readiness inspection complete.");
                showTextViewerDialog(getString(R.string.gpu_title), report.summary, false);
            });
        });
    }

    private void runValidationSuite() {
        runTask("Running Tests A–E…", () -> {
            setProgress(35, "Executing Root, Debian, CHROOT, Chrome & GPU checks…");
            String report = testRunner.runAllTests();
            runOnUiThread(() -> {
                setProgress(100, "Validation report ready.");
                showTextViewerDialog(getString(R.string.report_title), report, false);
            });
        });
    }

    private void openInteractiveShellDialog() {
        Dialog dialog = new Dialog(this, R.style.HamidOSDialogTheme);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_shell);
        applyDialogWidth(dialog);

        LinuxShell shell = chrootManager.createInteractiveShell();
        TextView tvTranscript = dialog.findViewById(R.id.tv_shell_transcript);
        ScrollView scrollOut = dialog.findViewById(R.id.scroll_shell_output);
        EditText etCmd = dialog.findViewById(R.id.et_shell_command);
        Button btnRun = dialog.findViewById(R.id.btn_shell_run);
        ImageButton btnClose = dialog.findViewById(R.id.btn_shell_close);

        tvTranscript.setText(shell.getTranscriptText());

        Runnable executeCurrent = () -> {
            String cmd = etCmd.getText().toString().trim();
            if (cmd.isEmpty()) return;
            etCmd.setText("");
            worker.execute(() -> {
                if (!rootManager.isRootGranted()) {
                    rootManager.checkRoot();
                }
                shell.run(cmd);
                runOnUiThread(() -> {
                    tvTranscript.setText(shell.getTranscriptText());
                    scrollOut.post(() -> scrollOut.fullScroll(View.FOCUS_DOWN));
                });
            });
        };

        btnRun.setOnClickListener(v -> executeCurrent.run());
        etCmd.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                executeCurrent.run();
                return true;
            }
            return false;
        });

        // Quick real CHROOT test buttons
        dialog.findViewById(R.id.chip_uname).setOnClickListener(v -> {
            etCmd.setText("/bin/uname -m");
            executeCurrent.run();
        });
        dialog.findViewById(R.id.chip_os).setOnClickListener(v -> {
            etCmd.setText("/bin/cat /etc/os-release");
            executeCurrent.run();
        });
        dialog.findViewById(R.id.chip_id).setOnClickListener(v -> {
            etCmd.setText("/usr/bin/id");
            executeCurrent.run();
        });
        dialog.findViewById(R.id.chip_ok).setOnClickListener(v -> {
            etCmd.setText("echo HAMIDOS_CHROOT_OK");
            executeCurrent.run();
        });
        dialog.findViewById(R.id.chip_dpkg).setOnClickListener(v -> {
            etCmd.setText("dpkg --print-architecture");
            executeCurrent.run();
        });
        dialog.findViewById(R.id.chip_chrome).setOnClickListener(v -> {
            etCmd.setText("/usr/bin/google-chrome-stable --version");
            executeCurrent.run();
        });

        btnClose.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void showTextViewerDialog(String title, String body, boolean showClearLogs) {
        Dialog dialog = new Dialog(this, R.style.HamidOSDialogTheme);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_text_viewer);
        applyDialogWidth(dialog);

        TextView tvTitle = dialog.findViewById(R.id.tv_viewer_title);
        TextView tvBody = dialog.findViewById(R.id.tv_viewer_body);
        Button btnCopy = dialog.findViewById(R.id.btn_viewer_copy);
        Button btnClear = dialog.findViewById(R.id.btn_viewer_clear);
        ImageButton btnClose = dialog.findViewById(R.id.btn_viewer_close);

        tvTitle.setText(title);
        tvBody.setText(body);

        if (showClearLogs) {
            btnClear.setVisibility(View.VISIBLE);
            btnClear.setOnClickListener(v -> {
                logger.clear();
                tvBody.setText("Logs cleared.");
                refreshConsolePreview();
                Toast.makeText(this, R.string.toast_logs_cleared, Toast.LENGTH_SHORT).show();
            });
        }

        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(title, tvBody.getText().toString()));
                Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show();
            }
        });
        btnClose.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void applyDialogWidth(Dialog dialog) {
        Window w = dialog.getWindow();
        if (w != null) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.94f);
            w.setAttributes(lp);
        }
    }

    private void runTask(String stageLabel, Runnable backgroundJob) {
        if (operationRunning) {
            Toast.makeText(this, "An operation is already running…", Toast.LENGTH_SHORT).show();
            return;
        }
        operationRunning = true;
        setControlsEnabled(false);
        pbSpinner.setVisibility(View.VISIBLE);
        setProgress(5, stageLabel);

        worker.execute(() -> {
            try {
                backgroundJob.run();
            } catch (Throwable t) {
                logger.error(TAG, "Unexpected error: " + t.getClass().getSimpleName() + " - " + t.getMessage());
                runOnUiThread(() -> setProgress(0, "Error: " + t.getMessage()));
            } finally {
                operationRunning = false;
                runOnUiThread(() -> {
                    pbSpinner.setVisibility(View.GONE);
                    setControlsEnabled(true);
                });
            }
        });
    }

    private void setControlsEnabled(boolean enabled) {
        btnRefresh.setEnabled(enabled);
        btnCheckRoot.setEnabled(enabled);
        btnInstallDebian.setEnabled(enabled);
        btnMountFs.setEnabled(enabled);
        btnStartChroot.setEnabled(enabled);
        btnStopChroot.setEnabled(enabled);
        btnInstallChrome.setEnabled(enabled);
        btnVerifyChrome.setEnabled(enabled);
        btnCheckGpu.setEnabled(enabled);
        btnRunTests.setEnabled(enabled);
        float alpha = enabled ? 1.0f : 0.55f;
        btnCheckRoot.setAlpha(alpha);
        btnInstallDebian.setAlpha(alpha);
        btnMountFs.setAlpha(alpha);
        btnStartChroot.setAlpha(alpha);
        btnStopChroot.setAlpha(alpha);
        btnInstallChrome.setAlpha(alpha);
        btnVerifyChrome.setAlpha(alpha);
        btnCheckGpu.setAlpha(alpha);
        btnRunTests.setAlpha(alpha);
    }

    private void setProgress(int percent, String stage) {
        int clamped = Math.max(0, Math.min(100, percent));
        pbHorizontal.setProgress(clamped);
        tvProgressPercent.setText(clamped + "%");
        tvProgressStage.setText(stage);
    }

    private void refreshConsolePreview() {
        List<Logger.LogEntry> entries = logger.snapshot();
        if (entries.isEmpty()) {
            tvConsoleOutput.setText(R.string.console_placeholder);
            return;
        }
        int start = Math.max(0, entries.size() - 18);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < entries.size(); i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(entries.get(i).format());
        }
        tvConsoleOutput.setText(sb.toString());
    }

    private int color(int resId) {
        return ContextCompat.getColor(this, resId);
    }
}
