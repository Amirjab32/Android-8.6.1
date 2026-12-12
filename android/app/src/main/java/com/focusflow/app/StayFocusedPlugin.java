package com.focusflow.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "StayFocused")
public class StayFocusedPlugin extends Plugin {

    @Override
    protected void handleOnResume() {
        CallGuardState.isMainUiVisible = true;
        Context context = getContext();
        if (context != null) {
            StayFocusedOverlayManager.hideOverlay(context);
        }
        super.handleOnResume();
    }

    @Override
    protected void handleOnPause() {
        CallGuardState.isMainUiVisible = false;
        Context context = getContext();
        if (context != null) {
            StayFocusedOverlayManager.enforceIfLocked(context);
        }
        super.handleOnPause();
    }

    @Override
    protected void handleOnDestroy() {
        Context context = getContext();
        if (context != null && !CallGuardState.isCallLocked) {
            StayFocusedOverlayManager.hideOverlay(context);
        }
        super.handleOnDestroy();
    }

    @PluginMethod
    public void getElapsedRealtimeMs(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("elapsedMs", SystemClock.elapsedRealtime());
        call.resolve(ret);
    }

    @PluginMethod
    public void canDrawOverlays(PluginCall call) {
        Context context = getContext();
        boolean granted = StayFocusedOverlayManager.canDrawOverlays(context);
        JSObject ret = new JSObject();
        ret.put("granted", granted);
        call.resolve(ret);
    }

    @PluginMethod
    public void openOverlaySettings(PluginCall call) {
        Context context = getContext();
        if (context == null) {
            JSObject ret = new JSObject();
            ret.put("opened", false);
            call.resolve(ret);
            return;
        }

        boolean opened = false;
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + context.getPackageName())
                );
            } else {
                intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.getPackageName())
                );
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            opened = true;
        } catch (Throwable err) {
            try {
                Intent fallback = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.getPackageName())
                );
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                opened = true;
            } catch (Throwable ignored) {}
        }

        JSObject ret = new JSObject();
        ret.put("opened", opened);
        call.resolve(ret);
    }

    @PluginMethod
    public void bringAppToFront(PluginCall call) {
        Context context = getContext();
        if (context == null) {
            resolveLaunch(call, false, "context_null");
            return;
        }

        if (!StayFocusedOverlayManager.canDrawOverlays(context)) {
            resolveLaunch(call, false, "overlay_permission_missing");
            return;
        }

        if (CallGuardState.isMainUiVisible) {
            resolveLaunch(call, true, "already_visible");
            return;
        }

        if (CallGuardState.isCallLocked) {
            StayFocusedOverlayManager.showOverlay(context);
        }
        boolean launched = StayFocusedOverlayManager.bringMainActivityToFront(context);
        resolveLaunch(call, launched, launched ? null : "launch_failed");
    }

    @PluginMethod
    public void startLock(PluginCall call) {
        startLockInternal(call);
    }

    @PluginMethod
    public void stopLock(PluginCall call) {
        stopLockInternal(call);
    }

    @PluginMethod
    public void startCallForegroundService(PluginCall call) {
        startLockInternal(call);
    }

    @PluginMethod
    public void stopCallForegroundService(PluginCall call) {
        stopLockInternal(call);
    }

    private void startLockInternal(PluginCall call) {
        Context context = getContext();
        if (context == null) {
            JSObject ret = new JSObject();
            ret.put("started", false);
            ret.put("reason", "context_null");
            call.resolve(ret);
            return;
        }

        String title = call.getString("title", "تماس صوتی فعال FocusFlow");
        String body = "برای ادامه و تکمیل مراحل تماس به برنامه بازگردید.";

        long gen = ++CallGuardState.lockGeneration;
        CallGuardState.isCallLocked = true;
        CallGuardState.activeTitle = title != null && !title.trim().isEmpty()
            ? title.trim()
            : "تماس صوتی فعال FocusFlow";
        CallGuardState.activeBody = body;

        boolean started = true;
        String reason = null;
        if (!StayFocusedCallService.isRunning()) {
            started = false;
            try {
                Intent serviceIntent = new Intent(context, StayFocusedCallService.class);
                serviceIntent.setAction(StayFocusedCallService.ACTION_START);
                serviceIntent.putExtra(StayFocusedCallService.EXTRA_LOCK_GEN, gen);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent);
                } else {
                    context.startService(serviceIntent);
                }
                started = true;
            } catch (Throwable t) {
                reason = t.getMessage() != null ? t.getMessage() : "service_start_failed";
            }
        }

        if (!CallGuardState.isMainUiVisible) {
            StayFocusedOverlayManager.enforceIfLocked(context);
        } else {
            StayFocusedOverlayManager.hideOverlay(context);
        }

        JSObject ret = new JSObject();
        ret.put("started", started);
        if (reason != null) ret.put("reason", reason);
        call.resolve(ret);
    }

    private void stopLockInternal(PluginCall call) {
        CallGuardState.lockGeneration++;
        CallGuardState.isCallLocked = false;
        Context context = getContext();
        if (context != null) {
            StayFocusedOverlayManager.hideOverlay(context);
            StayFocusedCallService.cancelAllCallNotifications(context);
            try {
                Intent serviceIntent = new Intent(context, StayFocusedCallService.class);
                context.stopService(serviceIntent);
            } catch (Throwable ignored) {}
        }
        JSObject ret = new JSObject();
        ret.put("stopped", true);
        call.resolve(ret);
    }

    private void resolveLaunch(PluginCall call, boolean launched, String reason) {
        JSObject ret = new JSObject();
        ret.put("launched", launched);
        if (reason != null) ret.put("reason", reason);
        call.resolve(ret);
    }
}
