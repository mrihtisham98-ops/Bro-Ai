
package com.bro.assistant;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.Set;

public class BroAccessibilityService extends AccessibilityService {

    private static volatile BroAccessibilityService instance;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    public static boolean isConnected() {
        return instance != null;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Events will be handled by BRO's action engine.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    private boolean isSelectedApp() {
        if (instance == null || getRootInActiveWindow() == null) {
            return false;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        CharSequence packageName = root.getPackageName();

        if (packageName == null) return false;

        SharedPreferences prefs =
            getSharedPreferences("bro_apps", MODE_PRIVATE);

        Set<String> apps =
            prefs.getStringSet("selected_packages", null);

        return apps != null && apps.contains(packageName.toString());
    }

    public static boolean clickText(String target) {
        if (instance == null || target == null) return false;

        final boolean[] result = {false};

        instance.handler.post(() -> {
            if (!instance.isSelectedApp()) return;

            AccessibilityNodeInfo root =
                instance.getRootInActiveWindow();

            if (root == null) return;

            result[0] = instance.findAndClick(root, target);
        });

        return result[0];
    }

    private boolean findAndClick(
        AccessibilityNodeInfo node,
        String target
    ) {
        if (node == null) return false;

        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();

        boolean matches =
            (text != null && text.toString().equalsIgnoreCase(target)) ||
            (description != null &&
             description.toString().equalsIgnoreCase(target));

        if (matches) {
            AccessibilityNodeInfo current = node;

            while (current != null) {
                if (current.isClickable()) {
                    return current.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                    );
                }

                current = current.getParent();
            }
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            if (findAndClick(node.getChild(i), target)) {
                return true;
            }
        }

        return false;
    }

    public static void goBack() {
        if (instance != null) {
            instance.handler.post(() ->
                instance.performGlobalAction(GLOBAL_ACTION_BACK)
            );
        }
    }
}
