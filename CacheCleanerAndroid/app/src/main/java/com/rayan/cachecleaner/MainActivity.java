package com.rayan.cachecleaner;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Process;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQUEST_CLEAR_CACHE = 4102;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final android.os.Handler mainHandler = new android.os.Handler();

    private TextView usageStatus;
    private TextView storageStatus;
    private TextView totalText;
    private TextView detailsText;
    private TextView noteText;
    private Button scanButton;
    private Button deleteButton;
    private Button usageButton;
    private Button storageButton;

    private long lastCacheBytes = -1L;
    private int scannedApps = 0;
    private int appsWithCache = 0;
    private boolean scanning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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
        super.onDestroy();
        executor.shutdownNow();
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

        TextView subtitle = text("يفحص كاش التطبيقات المثبّتة ويعرض الحجم قبل طلب التنظيف من أندرويد.", 15,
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

        TextView totalLabel = text("إجمالي الكاش الذي أبلغ عنه أندرويد", 14, Color.GRAY, false);
        card.addView(totalLabel, matchWrap());
        totalText = text("لم يتم الفحص بعد", 31, Color.rgb(20, 130, 92), true);
        LinearLayout.LayoutParams totalParams = matchWrap();
        totalParams.topMargin = dp(8);
        card.addView(totalText, totalParams);
        detailsText = text("افحص التطبيقات لمعرفة الحجم التقريبي.", 13, Color.DKGRAY, false);
        LinearLayout.LayoutParams detailsParams = matchWrap();
        detailsParams.topMargin = dp(8);
        card.addView(detailsText, detailsParams);

        usageStatus = text("إذن قراءة أحجام التطبيقات: غير مفعّل", 14, Color.rgb(100, 75, 20), true);
        storageStatus = text("إذن التنظيف: غير مفعّل", 14, Color.rgb(100, 75, 20), true);
        LinearLayout.LayoutParams status1 = matchWrap(); status1.topMargin = dp(20);
        root.addView(usageStatus, status1);
        LinearLayout.LayoutParams status2 = matchWrap(); status2.topMargin = dp(8);
        root.addView(storageStatus, status2);

        usageButton = button("تفعيل إذن قراءة أحجام التطبيقات");
        LinearLayout.LayoutParams b1 = matchWrap(); b1.topMargin = dp(12);
        root.addView(usageButton, b1);
        usageButton.setOnClickListener(v -> openUsageSettings());

        storageButton = button("تفعيل إذن إدارة الملفات للتنظيف");
        LinearLayout.LayoutParams b2 = matchWrap(); b2.topMargin = dp(8);
        root.addView(storageButton, b2);
        storageButton.setOnClickListener(v -> openAllFilesSettings());

        scanButton = button("فحص الكاش الآن");
        LinearLayout.LayoutParams b3 = matchWrap(); b3.topMargin = dp(22);
        root.addView(scanButton, b3);
        scanButton.setOnClickListener(v -> startScan());

        deleteButton = button("حذف الكاش عبر أندرويد");
        deleteButton.setBackgroundColor(Color.rgb(20, 130, 92));
        deleteButton.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams b4 = matchWrap(); b4.topMargin = dp(10);
        root.addView(deleteButton, b4);
        deleteButton.setOnClickListener(v -> requestSystemCacheClear());

        noteText = text(
                "مهم: الرقم هو مجموع cacheBytes الذي يتيحه أندرويد للتطبيقات التي أمكن فحصها. نافذة التنظيف الرسمية قد تزيل كاشاً خارجياً قابلاً للمسح فقط؛ لذلك قد تكون المساحة المسترجعة أقل من الرقم المعروض. لن يحذف التطبيق بيانات التطبيقات أو الحسابات أو الصور الشخصية.",
                13, Color.rgb(90, 97, 93), false);
        LinearLayout.LayoutParams noteParams = matchWrap();
        noteParams.topMargin = dp(22);
        root.addView(noteText, noteParams);

        TextView footer = text("لا إنترنت • لا إعلانات • لا حسابات", 12, Color.GRAY, false);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerParams = matchWrap(); footerParams.topMargin = dp(26);
        root.addView(footer, footerParams);

        setContentView(scroll);
    }

    private void refreshPermissions() {
        boolean usage = hasUsageAccess();
        boolean allFiles = hasAllFilesAccess();
        usageStatus.setText(usage ? "✓ إذن قراءة أحجام التطبيقات مفعّل" : "١) إذن قراءة أحجام التطبيقات غير مفعّل");
        usageStatus.setTextColor(usage ? Color.rgb(20, 130, 92) : Color.rgb(140, 92, 20));
        storageStatus.setText(allFiles ? "✓ إذن إدارة الملفات مفعّل" : "٢) إذن إدارة الملفات غير مفعّل");
        storageStatus.setTextColor(allFiles ? Color.rgb(20, 130, 92) : Color.rgb(140, 92, 20));
        usageButton.setEnabled(!usage);
        storageButton.setEnabled(!allFiles);
        scanButton.setEnabled(!scanning && usage);
        deleteButton.setEnabled(!scanning && allFiles && lastCacheBytes >= 0L);
        deleteButton.setAlpha((allFiles && lastCacheBytes >= 0L) ? 1f : 0.55f);
    }

    private boolean hasUsageAccess() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
        int mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private boolean hasAllFilesAccess() {
        return Environment.isExternalStorageManager();
    }

    private void openUsageSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void openAllFilesSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private void startScan() {
        if (!hasUsageAccess()) {
            openUsageSettings();
            return;
        }
        if (scanning) return;
        scanning = true;
        scanButton.setText("جارٍ فحص التطبيقات...");
        totalText.setText("جارٍ الفحص…");
        detailsText.setText("قد يستغرق الفحص بعض الوقت حسب عدد التطبيقات.");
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
                    total += cache;
                    scanned++;
                    if (cache > 0L) {
                        withCache++;
                        CharSequence label = pm.getApplicationLabel(app);
                        results.add(new AppCache(label == null ? app.packageName : label.toString(), cache));
                    }
                } catch (PackageManager.NameNotFoundException | IOException | SecurityException e) {
                    failed++;
                } catch (RuntimeException e) {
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
                scannedApps = finalScanned;
                appsWithCache = finalWithCache;
                totalText.setText(formatBytes(finalTotal));
                detailsText.setText("تم فحص " + finalScanned + " تطبيقاً. تطبيقات لديها كاش: "
                        + finalWithCache + ". تعذّر فحص: " + finalFailed + ".\n\nأعلى التطبيقات استهلاكاً:\n" + topApps);
                scanButton.setText("إعادة فحص الكاش");
                refreshPermissions();
            });
        });
    }

    private void requestSystemCacheClear() {
        if (!hasAllFilesAccess()) {
            openAllFilesSettings();
            return;
        }
        try {
            Intent intent = new Intent(StorageManager.ACTION_CLEAR_APP_CACHE);
            startActivityForResult(intent, REQUEST_CLEAR_CACHE);
        } catch (ActivityNotFoundException | SecurityException e) {
            detailsText.setText("تعذّر فتح أداة تنظيف الكاش من النظام. تأكد من منح إذن إدارة الملفات وأن إصدار أندرويد يدعم العملية.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CLEAR_CACHE) {
            if (resultCode == RESULT_OK) {
                totalText.setText("اكتمل طلب التنظيف");
                detailsText.setText("أبلغ أندرويد أن عملية تنظيف الكاش اكتملت. أعد الفحص لمعرفة الحجم المتبقي.");
                startScan();
            } else {
                detailsText.setText("لم يؤكد أندرويد اكتمال التنظيف. قد تكون ألغيت العملية أو حدث تعذّر.");
            }
        }
        refreshPermissions();
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " بايت";
        double value = bytes;
        String[] units = {"بايت", "KB", "MB", "GB", "TB"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024.0;
            unit++;
        }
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
