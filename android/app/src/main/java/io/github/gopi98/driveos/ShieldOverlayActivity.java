package io.github.gopi98.driveos;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

public class ShieldOverlayActivity extends AppCompatActivity {
    public static final String EXTRA_PACKAGE_NAME = "extra_package_name";
    public static final String EXTRA_APP_NAME = "extra_app_name";
    public static final String EXTRA_EXPIRED = "extra_expired";

    private String targetPackage = "";
    private String targetAppName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#050505"));
        getWindow().setNavigationBarColor(Color.parseColor("#050505"));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                goToHomeScreen();
            }
        });

        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        targetPackage = intent != null ? intent.getStringExtra(EXTRA_PACKAGE_NAME) : "";
        targetAppName = intent != null ? intent.getStringExtra(EXTRA_APP_NAME) : "";
        boolean isExpired = intent != null && intent.getBooleanExtra(EXTRA_EXPIRED, false);

        if (targetPackage == null) targetPackage = "";
        if (targetAppName == null || targetAppName.isEmpty()) targetAppName = targetPackage;

        buildUi(isExpired);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    private GradientDrawable roundedBg(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        if (strokeHex != null) {
            gd.setStroke(dp(1), Color.parseColor(strokeHex));
        }
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private void buildUi(boolean isExpired) {
        int vaultBalance = BlockerStore.getVaultBalance(this);
        String topGoal = BlockerStore.getTopGoalTitle(this);
        int blockedToday = BlockerStore.getBlockedCountToday(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#050505"));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(24), dp(48), dp(24), dp(36));
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
            );
            v.setPadding(dp(24), dp(24) + bars.top, dp(24), dp(24) + bars.bottom);
            return insets;
        });
        scroll.addView(root);

        // Top Shield Pill
        TextView badge = new TextView(this);
        badge.setText(isExpired ? "TIME'S UP • AUTO-LOCKED" : "DRIVE OS • VAULT SHIELD");
        badge.setTextColor(Color.parseColor(isExpired ? "#FB7185" : "#22D3EE"));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setLetterSpacing(0.14f);
        badge.setPadding(dp(14), dp(7), dp(14), dp(7));
        badge.setBackground(roundedBg(isExpired ? "#2A0B14" : "#082F49", isExpired ? "#881337" : "#155E75", 999));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        badgeLp.bottomMargin = dp(24);
        root.addView(badge, badgeLp);

        // App Icon
        ImageView iconView = new ImageView(this);
        Drawable appIcon = loadAppIcon(targetPackage);
        if (appIcon != null) {
            iconView.setImageDrawable(appIcon);
        } else {
            iconView.setImageResource(android.R.drawable.ic_lock_lock);
        }
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        iconLp.bottomMargin = dp(16);
        root.addView(iconView, iconLp);

        // Title
        TextView title = new TextView(this);
        title.setText(targetAppName + " is Locked");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        titleLp.bottomMargin = dp(8);
        root.addView(title, titleLp);

        // Subtitle
        TextView subtitle = new TextView(this);
        subtitle.setText(isExpired
            ? "Your unlock pass expired. Return to your priorities or earn more Vault minutes."
            : "Take a breath before scrolling. Use earned Vault time or convince the AI Gatekeeper.");
        subtitle.setTextColor(Color.parseColor("#94A3B8"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        subLp.bottomMargin = dp(24);
        root.addView(subtitle, subLp);

        // Goal + Vault Card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(roundedBg("#0F172A", "#1E293B", 22));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cardLp.bottomMargin = dp(20);
        root.addView(card, cardLp);

        TextView vaultLabel = new TextView(this);
        vaultLabel.setText("AVAILABLE VAULT BALANCE");
        vaultLabel.setTextColor(Color.parseColor("#64748B"));
        vaultLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        vaultLabel.setTypeface(null, Typeface.BOLD);
        vaultLabel.setLetterSpacing(0.14f);
        card.addView(vaultLabel);

        TextView vaultVal = new TextView(this);
        vaultVal.setText(vaultBalance + " mins");
        vaultVal.setTextColor(Color.parseColor(vaultBalance > 0 ? "#34D399" : "#FB7185"));
        vaultVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        vaultVal.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams vvLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        vvLp.topMargin = dp(4);
        card.addView(vaultVal, vvLp);

        if (topGoal != null && !topGoal.isEmpty()) {
            View divider = new View(this);
            divider.setBackgroundColor(Color.parseColor("#1E293B"));
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            );
            divLp.topMargin = dp(14);
            divLp.bottomMargin = dp(12);
            card.addView(divider, divLp);

            TextView goalCaption = new TextView(this);
            goalCaption.setText("ACTIVE FOCUS PRIORITY");
            goalCaption.setTextColor(Color.parseColor("#64748B"));
            goalCaption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            goalCaption.setTypeface(null, Typeface.BOLD);
            goalCaption.setLetterSpacing(0.12f);
            card.addView(goalCaption);

            TextView goalText = new TextView(this);
            goalText.setText(topGoal);
            goalText.setTextColor(Color.parseColor("#E2E8F0"));
            goalText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            goalText.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams gtLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            gtLp.topMargin = dp(4);
            card.addView(goalText, gtLp);
        }

        if (blockedToday > 0) {
            TextView stats = new TextView(this);
            stats.setText("Shielded " + blockedToday + " time" + (blockedToday == 1 ? "" : "s") + " today");
            stats.setTextColor(Color.parseColor("#64748B"));
            stats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            stLp.topMargin = dp(10);
            card.addView(stats, stLp);
        }

        String strictness = BlockerStore.getStrictness(this);
        boolean isStrict = "strict".equalsIgnoreCase(strictness);

        // Primary CTA: Return to Drive OS to add/redeem time
        Button driveBtn = makeButton(
            "Open Drive OS (Redeem / Add Time)",
            "#0891B2",
            "#22D3EE",
            Color.WHITE
        );
        driveBtn.setOnClickListener(v -> openDriveOsTasks());
        LinearLayout.LayoutParams driveLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54)
        );
        driveLp.bottomMargin = dp(12);
        root.addView(driveBtn, driveLp);

        // Ask AI Gatekeeper Button (Threshold style)
        Button gkBtn = makeButton(
            "Ask AI Gatekeeper",
            "#2563EB",
            "#60A5FA",
            Color.WHITE
        );
        gkBtn.setOnClickListener(v -> openGatekeeperInMainApp());
        LinearLayout.LayoutParams gkLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
        );
        gkLp.bottomMargin = dp(12);
        root.addView(gkBtn, gkLp);

        // Quick Vault Unlock Row (hidden in Strict mode so user must open Drive OS)
        if (!isStrict && vaultBalance >= 1) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            );
            rowLp.bottomMargin = dp(12);
            root.addView(row, rowLp);

            Button btn1 = makeButton(
                "Quick 1m (Vault)",
                "#0F172A",
                "#0891B2",
                Color.parseColor("#67E8F9")
            );
            btn1.setOnClickListener(v -> unlockWithVault(1));
            LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            b1Lp.rightMargin = vaultBalance >= 5 ? dp(8) : 0;
            row.addView(btn1, b1Lp);

            if (vaultBalance >= 5) {
                Button btn5 = makeButton("Quick 5m (Vault)", "#0F172A", "#0891B2", Color.parseColor("#67E8F9"));
                btn5.setOnClickListener(v -> unlockWithVault(5));
                LinearLayout.LayoutParams b5Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
                b5Lp.leftMargin = dp(8);
                row.addView(btn5, b5Lp);
            }
        }

        // Return to Focus / Home Button
        Button homeBtn = makeButton(
            "Return to Focus (Close App)",
            "#111827",
            "#334155",
            Color.parseColor("#E2E8F0")
        );
        homeBtn.setOnClickListener(v -> goToHomeScreen());
        LinearLayout.LayoutParams homeLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(50)
        );
        root.addView(homeBtn, homeLp);

        setContentView(scroll);
    }

    private Button makeButton(String text, String fillHex, String strokeHex, int textColor) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setBackground(roundedBg(fillHex, strokeHex, 16));
        return btn;
    }

    private Drawable loadAppIcon(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private void unlockWithVault(int minutes) {
        if (targetPackage == null || targetPackage.isEmpty()) return;
        String reason = "Unlocked " + targetAppName + " (" + minutes + "m from Shield)";
        boolean ok = BlockerStore.deductVaultFromShield(this, minutes, reason);
        if (!ok) {
            Toast.makeText(this, "Not enough Vault minutes", Toast.LENGTH_SHORT).show();
            return;
        }

        BlockerStore.grantTempPass(this, targetPackage, minutes);
        BlockerMonitorService.ensureRunning(this);
        AppBlockerPlugin.notifyVaultUpdatedFromShield();

        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(targetPackage);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(launch);
            }
        } catch (Exception ignored) {}
        finish();
    }

    private void openGatekeeperInMainApp() {
        BlockerStore.setPendingGatekeeper(this, targetPackage, targetAppName);
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("shield_action", "gatekeeper");
        intent.putExtra("shield_pkg", targetPackage);
        intent.putExtra("shield_app", targetAppName);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void openDriveOsTasks() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void goToHomeScreen() {
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(homeIntent);
        finish();
    }
}
