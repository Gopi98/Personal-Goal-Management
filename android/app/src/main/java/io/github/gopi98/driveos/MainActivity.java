package io.github.gopi98.driveos;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(AppBlockerPlugin.class);
        registerPlugin(GoogleAuthPlugin.class);
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#050505"));
        getWindow().setNavigationBarColor(Color.parseColor("#050505"));
        handleShieldIntent(getIntent());
        handleAuthIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShieldIntent(intent);
        handleAuthIntent(intent);
    }

    private void handleShieldIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getStringExtra("shield_action");
        if ("gatekeeper".equals(action)) {
            String pkg = intent.getStringExtra("shield_pkg");
            String appName = intent.getStringExtra("shield_app");
            if (pkg != null && !pkg.isEmpty()) {
                BlockerStore.setPendingGatekeeper(this, pkg, appName);
                AppBlockerPlugin.notifyGatekeeperRequested(pkg, appName);
            }
        }
    }

    private void handleAuthIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            boolean handled = GoogleAuthPlugin.handleDeepLinkUri(this, intent.getData());
            if (handled) {
                intent.setData(null);
            }
        }
    }
}
