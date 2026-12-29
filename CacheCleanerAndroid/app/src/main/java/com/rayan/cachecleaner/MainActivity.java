package com.rayan.cachecleaner;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.IBinder;
import android.os.Process;
import android.os.StatFs;
import android.os.UserHandle;
import android.provider.Settings;
import android.os.storage.StorageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private static final int REQUEST_SHIZUKU_PERMISSION = 4103;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final android.os.Handler mainHandler = new android.os.Handler();

    private TextView usageStatus;
    private TextView shizukuStatus;
    private TextView totalText;
    private TextView detailsText;
    private TextView noteText;
    private Button scanButton;
    private Button deleteButton;
    private Button usageButton;
    private Button shizukuButton;

    private long lastCacheBytes = -1L;
    private long availableBeforeCleanup = -1L;
    private long pendingTargetBytes = -1L;
    private boolean scanning = false;
    private boolean cleanupPending = false;
    private boolean serviceBound = false;
    private ICacheCleanerService remoteService;

    private final Shizuku.OnRequestPermissionResultListener permissionListener = (requestCode, grantResult) -> {
        if (requestCode != REQUEST_SHIZUKU_PERMISSION) return;
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            refreshPermissions();
            if (cleanupPending) bindCleanerService();
        } else {
            cleanupPending = false;
            detailsText.setText("لم يتم منح منظّف الكاش إذن Shizuku. افتح Shizuku واسمح للتطبيق من قائمة التطبيقات المعتمدة.");
            refreshPermissions();
        }
    };

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = this::refreshPermissions;
    private final Shizuku.OnBinderDeadListener binderDeadListener = this::refreshPermissions;

    private final ServiceConnection userServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            remoteService = ICacheCleanerService.Stub.asInterface(binder);
            serviceBound = true;
            if (cleanupPending) executeCleanup();
            refreshPermissions();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            remoteService = null;
            serviceBound = false;
            refreshPermissions();
        }
    };

    private Shizuku.UserServiceArgs userServiceArgs() {
        return new Shizuku.UserServiceArgs(
                new ComponentName(getPackageName(), CacheCleanerUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("cachecleaner")
                .tag("CacheCleanerShizukuService")
                .version(2);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Shizuku.addRequestPermissionResultListener(permissionListener);
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        buildUi();
        refreshPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (usageStatus != null) refreshPermissions();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener);
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        if (serviceBound) {
            try { Shizuku.unbindUserService(userServiceArgs(), userServiceConnection, false); }
            catch (RuntimeException ignored) { }
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(245, 247, 246));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(26), dp(20), dp(28));
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        scroll.addView(root);

        TextView title = text("منظّف الكاش", 27, Color.rgb(25, 45, 38), true);
        root.addView(title, matchWrap());
        TextView subtitle = text("يفحص كاش التطبيقات المثبّتة، ثم يطلب من نظام أندرويد تحرير أكبر قدر ممكن من الكاش عبر Shizuku.", 15,
                Color.rgb(91, 103, 97), false);
        LinearLayout.LayoutParams subParams = matchWrap();
        subParams.topMargin = dp(8);
        root.addView(subtitle, subParams);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(20), dp(18), dp(20));
        card.setBackgroundColor(Color.WHITE);
        card.setElevation(dp(2));
        LinearLayout.LayoutParams cardParams = matchWrap();
        cardParams.topMargin = dp(24);
        root.addView(card, cardParams);

        card.addView(text("إجمالي الكاش الذي أبلغ عنه أندرويد", 14, Color.GRAY, false), matchWrap());
        totalText = text("لم يتم الفحص بعد", 31, Color.rgb(20, 130, 92), true);
        LinearLayout.LayoutParams totalParams = matchWrap();
        totalParams.topMargin = dp(8);
        card.addView(totalText, totalParams);
        detailsText = text("افحص التطبيقات لمعرفة حجم الكاش الذي أبلغ عنه النظام.", 13, Color.DKGRAY, false);
        LinearLayout.LayoutParams detailsParams = matchWrap();
        detailsParams.topMargin = dp(8);
        card.addView(detailsText, detailsParams);

        usageStatus = text("إذن قراءة أحجام التطبيقات: غير مفعّل", 14, Color.rgb(100, 75, 20), true);
        shizukuStatus = text("Shizuku: غير متصل", 14, Color.rgb(100, 75, 20), true);
        LinearLayout.LayoutParams status1 = matchWrap(); status1.topMargin = dp(20);
        root.addView(usageStatus, status1);
        LinearLayout.LayoutParams status2 = matchWrap(); status2.topMargin = dp(8);
        root.addView(shizukuStatus, status2);

        usageButton = button("تفعيل إذن قراءة أحجام التطبيقات");
        LinearLayout.LayoutParams b1 = matchWrap(); b1.topMargin = dp(12);
        root.addView(usageButton, b1);
        usageButton.setOnClickListener(v -> openUsageSettings());

        shizukuButton = button("ربط Shizuku ومنح الإذن للتطبيق");
        LinearLayout.LayoutParams b2 = matchWrap(); b2.topMargin = dp(8);
        root.addView(shizukuButton, b2);
        shizukuButton.setOnClickListener(v -> connectShizuku());

        scanButton = button("فحص الكاش الآن");
        LinearLayout.LayoutParams b3 = matchWrap(); b3.topMargin = dp(22);
        root.addView(scanButton, b3);
        scanButton.setOnClickListener(v -> startScan());

        deleteButton = button("حذف أكبر قدر ممكن من الكاش عبر Shizuku");
        deleteButton.setBackgroundColor(Color.rgb(20, 130, 92));
        deleteButton.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams b4 = matchWrap(); b4.topMargin = dp(10);
        root.addView(deleteButton, b4);
        deleteButton.setOnClickListener(v -> confirmCleanup());

        noteText = text(
                "مهم: يستخدم التطبيق أمر أندرويد الرسمي pm trim-caches عبر Shizuku. يحذف النظام ملفات الكاش المؤهلة حسب سياسة التخزين وترتيب آخر استخدام، وقد لا يزيل كل الكاش. الرقم المعروض تقدير من StorageStatsManager، وليس وعداً بالمساحة التي ستُسترجع. لا يحذف التطبيق بيانات التطبيقات أو الحسابات أو الصور الشخصية.",
                13, Color.rgb(90, 97, 93), false);
        LinearLayout.LayoutParams noteParams = matchWrap();
        noteParams.topMargin = dp(22);
        root.addView(noteText, noteParams);

        TextView footer = text("لا إنترنت • لا إعلانات • لا حسابات • لا يحتاج Root", 12, Color.GRAY, false);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerParams = matchWrap(); footerParams.topMargin = dp(26);
        root.addView(footer, footerParams);
        setContentView(scroll);
    }

    private void refreshPermissions() {
        if (usageStatus == null) return;
        boolean usage = hasUsageAccess();
        boolean running = isShizukuRunning();
        boolean granted = running && hasShizukuPermission();
        usageStatus.setText(usage ? "✓ إذن قراءة أحجام التطبيقات مفعّل" : "١) إذن قراءة أحجام التطبيقات غير مفعّل");
        usageStatus.setTextColor(usage ? Color.rgb(20, 130, 92) : Color.rgb(140, 92, 20));
        if (!running) {
            shizukuStatus.setText("٢) Shizuku غير متصل. افتح Shizuku وشغّل الخدمة عبر التصحيح اللاسلكي.");
            shizukuStatus.setTextColor(Color.rgb(140, 92, 20));
        } else if (!granted) {
            shizukuStatus.setText("٢) Shizuku يعمل، لكن التطبيق لم يحصل على الإذن بعد.");
            shizukuStatus.setTextColor(Color.rgb(140, 92, 20));
        } else {
            shizukuStatus.setText("✓ Shizuku متصل وإذن التطبيق مفعّل (UID " + safeShizukuUid() + ")");
            shizukuStatus.setTextColor(Color.rgb(20, 130, 92));
        }
        usageButton.setEnabled(!usage);
        shizukuButton.setEnabled(true);
        scanButton.setEnabled(!scanning && usage);
        deleteButton.setEnabled(!scanning && usage && granted && lastCacheBytes > 0L);
        deleteButton.setAlpha((!scanning && usage && granted && lastCacheBytes > 0L) ? 1f : 0.55f);
    }

    private boolean hasUsageAccess() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
        int mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private boolean isShizukuRunning() {
        try { return Shizuku.pingBinder(); }
        catch (RuntimeException e) { return false; }
    }

    private boolean hasShizukuPermission() {
        if (!isShizukuRunning()) return false;
        try { return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (RuntimeException e) { return false; }
    }

    private int safeShizukuUid() {
        try { return Shizuku.getUid(); }
        catch (RuntimeException e) { return -1; }
    }

    private void openUsageSettings() {
        try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private void connectShizuku() {
        if (!isShizukuRunning()) {
            Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) startActivity(launch);
            else detailsText.setText("لم يتم العثور على تطبيق Shizuku. ثبّته وشغّل الخدمة أولاً.");
            return;
        }
        if (hasShizukuPermission()) {
            detailsText.setText("Shizuku متصل والإذن مفعّل. أعد الفحص ثم اضغط حذف الكاش.");
            refreshPermissions();
            return;
        }
        try {
            Shizuku.requestPermission(REQUEST_SHIZUKU_PERMISSION);
            detailsText.setText("وافق على طلب الإذن الذي سيظهر من Shizuku.");
        } catch (RuntimeException e) {
            detailsText.setText("تعذّر طلب إذن Shizuku: " + e.getMessage());
        }
    }

    private void startScan() {
        if (!hasUsageAccess()) { openUsageSettings(); return; }
        if (scanning) return;
        scanning = true;
        scanButton.setText("جارٍ فحص التطبيقات...");
        totalText.setText("جارٍ الفحص…");
        detailsText.setText("يتم فحص أحجام الكاش للتطبيقات التي يسمح النظام بقراءتها.");
        refreshPermissions();

        executor.execute(() -> {
            long total = 0L;
            int scanned = 0;
            int withCache = 0;
            int failed = 0;
            List<AppCache> results = new ArrayList<>();
            StorageStatsManager statsManager = getSystemService(StorageStatsManager.class);
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            UserHandle user = Process.myUserHandle();

            for (ApplicationInfo app : apps) {
                try {
                    StorageStats stats = statsManager.queryStatsForPackage(
                            StorageManager.UUID_DEFAULT, app.packageName, user);
                    long cache = Math.max(0L, stats.getCacheBytes());
                    total = safeAdd(total, cache);
                    scanned++;
                    if (cache > 0L) {
                        withCache++;
                        CharSequence label = pm.getApplicationLabel(app);
                        results.add(new AppCache(label == null ? app.packageName : label.toString(), cache));
                    }
                } catch (PackageManager.NameNotFoundException | IOException | RuntimeException e) {
                    failed++;
                }
            }

            final long finalTotal = total;
            final int finalScanned = scanned;
            final int finalWithCache = withCache;
            final int finalFailed = failed;
            results.sort((a, b) -> Long.compare(b.bytes, a.bytes));
            StringBuilder list = new StringBuilder();
            int shown = Math.min(10, results.size());
            for (int i = 0; i < shown; i++) {
                AppCache item = results.get(i);
                list.append(i + 1).append(". ").append(item.name)
                        .append(" — ").append(formatBytes(item.bytes)).append("\n");
            }
            if (shown == 0) list.append("لم يعثر على كاش قابل للعرض.");
            final String topApps = list.toString();

            mainHandler.post(() -> {
                scanning = false;
                lastCacheBytes = finalTotal;
                totalText.setText(formatBytes(finalTotal));
                detailsText.setText("تم فحص " + finalScanned + " تطبيقاً. تطبيقات لديها كاش: "
                        + finalWithCache + ". تعذّر فحص: " + finalFailed + ".\n\nأعلى التطبيقات استهلاكاً:\n" + topApps);
                scanButton.setText("إعادة فحص الكاش");
                refreshPermissions();
            });
        });
    }

    private void confirmCleanup() {
        if (lastCacheBytes <= 0L) return;
        new AlertDialog.Builder(this)
                .setTitle("تنظيف كاش التطبيقات")
                .setMessage("سيطلب التطبيق من أندرويد تحرير أكبر قدر ممكن من الكاش المؤهل.\n\nالحجم الذي أبلغ عنه النظام: "
                        + formatBytes(lastCacheBytes) + "\n\nلن تُحذف بيانات التطبيقات أو الحسابات أو الصور الشخصية. قد لا يستطيع النظام تحرير كامل الحجم.")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("بدء التنظيف", (dialog, which) -> beginCleanup())
                .show();
    }

    private void beginCleanup() {
        if (!hasUsageAccess()) { openUsageSettings(); return; }
        if (!isShizukuRunning()) {
            detailsText.setText("Shizuku غير متصل. افتح Shizuku وشغّل الخدمة، ثم أعد المحاولة.");
            refreshPermissions();
            return;
        }
        if (!hasShizukuPermission()) {
            cleanupPending = true;
            try { Shizuku.requestPermission(REQUEST_SHIZUKU_PERMISSION); }
            catch (RuntimeException e) { cleanupPending = false; detailsText.setText("تعذّر طلب إذن Shizuku: " + e.getMessage()); }
            return;
        }
        cleanupPending = true;
        bindCleanerService();
    }

    private void bindCleanerService() {
        if (serviceBound && remoteService != null) { executeCleanup(); return; }
        try {
            Shizuku.bindUserService(userServiceArgs(), userServiceConnection);
            detailsText.setText("جارٍ الاتصال بخدمة التنظيف الآمنة عبر Shizuku…");
        } catch (RuntimeException e) {
            cleanupPending = false;
            detailsText.setText("تعذّر تشغيل خدمة التنظيف: " + e.getMessage());
            refreshPermissions();
        }
    }

    private void executeCleanup() {
        if (!cleanupPending || remoteService == null || scanning) return;
        cleanupPending = false;
        scanning = true;
        scanButton.setEnabled(false);
        deleteButton.setEnabled(false);
        totalText.setText("جارٍ تنظيف الكاش…");
        detailsText.setText("يطلب التطبيق من أندرويد تنظيف ملفات الكاش المؤهلة. قد تستغرق العملية بعض الوقت.");
        refreshPermissions();

        final long beforeFree;
        final long targetFree;
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            beforeFree = stat.getAvailableBytes();
            targetFree = safeAdd(beforeFree, lastCacheBytes);
            availableBeforeCleanup = beforeFree;
        } catch (RuntimeException e) {
            scanning = false;
            detailsText.setText("تعذّر قياس المساحة المتاحة: " + e.getMessage());
            refreshPermissions();
            return;
        }

        executor.execute(() -> {
            String result;
            try {
                int serviceUid = remoteService.getUid();
                if (serviceUid != 2000 && serviceUid != 0) {
                    throw new SecurityException("Unexpected Shizuku service UID: " + serviceUid);
                }
                result = "service UID=" + serviceUid + "\n" + remoteService.trimCaches(targetFree);
            } catch (Exception e) {
                result = "ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            final String commandResult = result;
            long afterFree = -1L;
            try { afterFree = new StatFs(Environment.getDataDirectory().getAbsolutePath()).getAvailableBytes(); }
            catch (RuntimeException ignored) { }
            final long finalAfterFree = afterFree;
            mainHandler.post(() -> {
                scanning = false;
                long recovered = (availableBeforeCleanup >= 0L && finalAfterFree >= 0L)
                        ? Math.max(0L, finalAfterFree - availableBeforeCleanup) : -1L;
                String msg = "انتهى طلب التنظيف عبر Shizuku.\n";
                if (recovered >= 0L) msg += "الزيادة الفعلية في المساحة الحرة: " + formatBytes(recovered) + "\n";
                msg += "نتيجة أمر النظام: " + commandResult;
                totalText.setText("اكتمل طلب التنظيف");
                detailsText.setText(msg + "\n\nجارٍ إعادة فحص الكاش المتبقي…");
                refreshPermissions();
                startScan();
            });
        });
    }

    private long safeAdd(long a, long b) {
        if (b > 0L && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        return a + b;
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " بايت";
        double value = bytes;
        String[] units = {"بايت", "KB", "MB", "GB", "TB"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) { value /= 1024.0; unit++; }
        return new DecimalFormat("0.##").format(value) + " " + units[unit];
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setGravity(Gravity.RIGHT);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setLineSpacing(dp(3), 1f);
        return view;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setMinHeight(dp(50));
        return button;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class AppCache {
        final String name;
        final long bytes;
        AppCache(String name, long bytes) { this.name = name; this.bytes = bytes; }
    }
}
