package com.focusflow.app;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CallRingtonePlugin.class);
        registerPlugin(StayFocusedPlugin.class);
        super.onCreate(savedInstanceState);
        if (!CallGuardState.isCallLocked) {
            StayFocusedCallService.cancelServiceNotifications(getApplicationContext());
        }
    }

    @Override
    public void onResume() {
        CallGuardState.isMainUiVisible = true;
        StayFocusedOverlayManager.hideOverlay(getApplicationContext());
        super.onResume();
    }

    @Override
    public void onPause() {
        super.onPause();
        CallGuardState.isMainUiVisible = false;
        if (isChangingConfigurations()) {
            StayFocusedOverlayManager.syncState(getApplicationContext());
        } else {
            StayFocusedOverlayManager.enforceIfLocked(getApplicationContext());
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        CallGuardState.isMainUiVisible = false;
        if (isChangingConfigurations()) {
            StayFocusedOverlayManager.syncState(getApplicationContext());
        } else {
            StayFocusedOverlayManager.enforceIfLocked(getApplicationContext());
        }
    }

    @Override
    public void onDestroy() {
        CallGuardState.isMainUiVisible = false;
        if (!isChangingConfigurations() && !CallGuardState.isCallLocked) {
            StayFocusedOverlayManager.hideOverlay(getApplicationContext());
        }
        super.onDestroy();
    }
}
