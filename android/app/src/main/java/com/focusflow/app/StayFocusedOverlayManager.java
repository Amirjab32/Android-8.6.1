package com.focusflow.app;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class StayFocusedOverlayManager {

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final String DEFAULT_BLOCK_MESSAGE = "تماس فعال است — امکان خروج وجود ندارد";
    private static final String RETURN_BUTTON_LABEL = "بازگشت به تماس";

    private static View overlayView = null;
    private static TextView subtitleTextView = null;
    private static WindowManager cachedWindowManager = null;

    private StayFocusedOverlayManager() {}

    public static boolean canDrawOverlays(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(context.getApplicationContext());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void syncState(Context context) {
        if (context == null) return;
        final Context appContext = context.getApplicationContext();
        runOnMainThread(new Runnable() {
            @Override
            public void run() {
                if (CallGuardState.isCallLocked && !CallGuardState.isMainUiVisible) {
                    showOverlayOnMainThread(appContext);
                } else {
                    hideOverlayOnMainThread(appContext);
                }
            }
        });
    }

    public static void enforceIfLocked(Context context) {
        if (context == null) return;
        if (!CallGuardState.isCallLocked || CallGuardState.isMainUiVisible) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        runOnMainThread(new Runnable() {
            @Override
            public void run() {
                if (!CallGuardState.isCallLocked || CallGuardState.isMainUiVisible) {
                    hideOverlayOnMainThread(appContext);
                    return;
                }
                showOverlayOnMainThread(appContext);
                bringMainActivityToFront(appContext);
            }
        });
    }

    public static void showOverlay(Context context) {
        if (context == null) return;
        final Context appContext = context.getApplicationContext();
        runOnMainThread(new Runnable() {
            @Override
            public void run() {
                showOverlayOnMainThread(appContext);
            }
        });
    }

    public static void hideOverlay(Context context) {
        if (context == null) return;
        final Context appContext = context.getApplicationContext();
        runOnMainThread(new Runnable() {
            @Override
            public void run() {
                hideOverlayOnMainThread(appContext);
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static void showOverlayOnMainThread(Context appContext) {
        if (!CallGuardState.isCallLocked || CallGuardState.isMainUiVisible) {
            hideOverlayOnMainThread(appContext);
            return;
        }
        if (!canDrawOverlays(appContext)) {
            return;
        }

        WindowManager wm = getWindowManager(appContext);
        if (wm == null) return;

        if (overlayView != null) {
            if (overlayView.isAttachedToWindow()) {
                updateOverlaySubtitleText();
                return;
            }
            overlayView = null;
            subtitleTextView = null;
        }

        View created = buildBlockingView(appContext);
        int windowType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.CENTER;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        try {
            wm.addView(created, params);
            overlayView = created;
        } catch (Throwable ignored) {
            overlayView = null;
            subtitleTextView = null;
        }
    }

    private static void hideOverlayOnMainThread(Context appContext) {
        View view = overlayView;
        overlayView = null;
        subtitleTextView = null;
        if (view == null) return;

        WindowManager wm = getWindowManager(appContext);
        if (wm == null) return;

        try {
            wm.removeViewImmediate(view);
        } catch (Throwable err) {
            try {
                wm.removeView(view);
            } catch (Throwable ignored) {}
        }
    }

    private static WindowManager getWindowManager(Context appContext) {
        if (cachedWindowManager != null) return cachedWindowManager;
        try {
            Object service = appContext.getSystemService(Context.WINDOW_SERVICE);
            if (service instanceof WindowManager) {
                cachedWindowManager = (WindowManager) service;
            }
        } catch (Throwable ignored) {}
        return cachedWindowManager;
    }

    private static View buildBlockingView(final Context appContext) {
        FrameLayout root = new FrameLayout(appContext);
        root.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
        root.setBackgroundColor(Color.parseColor("#0d0d0d"));
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setClickable(true);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return true;
            }
        });
        root.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                return keyCode == KeyEvent.KEYCODE_BACK
                    || keyCode == KeyEvent.KEYCODE_HOME
                    || keyCode == KeyEvent.KEYCODE_APP_SWITCH;
            }
        });

        LinearLayout card = new LinearLayout(appContext);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int cardPadH = dp(appContext, 24);
        int cardPadV = dp(appContext, 28);
        card.setPadding(cardPadH, cardPadV, cardPadH, cardPadV);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#111114"));
        cardBg.setCornerRadius(dp(appContext, 16));
        cardBg.setStroke(dp(appContext, 1), Color.argb(26, 255, 255, 255));
        card.setBackground(cardBg);

        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        );
        int sideMargin = dp(appContext, 24);
        cardParams.setMargins(sideMargin, sideMargin, sideMargin, sideMargin);
        card.setLayoutParams(cardParams);

        TextView badge = new TextView(appContext);
        badge.setText("FocusFlow — قفل تماس فعال");
        badge.setTextColor(Color.parseColor("#6366f1"));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        badgeParams.bottomMargin = dp(appContext, 14);
        card.addView(badge, badgeParams);

        TextView messageView = new TextView(appContext);
        messageView.setText(DEFAULT_BLOCK_MESSAGE);
        messageView.setTextColor(Color.parseColor("#fafafa"));
        messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        messageView.setTypeface(Typeface.DEFAULT_BOLD);
        messageView.setGravity(Gravity.CENTER);
        messageView.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        messageView.setLineSpacing(dp(appContext, 4), 1.15f);
        LinearLayout.LayoutParams msgParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        msgParams.bottomMargin = dp(appContext, 10);
        card.addView(messageView, msgParams);

        TextView subView = new TextView(appContext);
        subView.setTextColor(Color.parseColor("#a1a1aa"));
        subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subView.setGravity(Gravity.CENTER);
        subView.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        subView.setLineSpacing(dp(appContext, 3), 1.1f);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        subParams.bottomMargin = dp(appContext, 22);
        card.addView(subView, subParams);
        subtitleTextView = subView;
        updateOverlaySubtitleText();

        Button returnButton = new Button(appContext);
        returnButton.setText(RETURN_BUTTON_LABEL);
        returnButton.setTextColor(Color.parseColor("#ffffff"));
        returnButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        returnButton.setTypeface(Typeface.DEFAULT_BOLD);
        returnButton.setAllCaps(false);
        returnButton.setGravity(Gravity.CENTER);
        returnButton.setPadding(dp(appContext, 24), dp(appContext, 13), dp(appContext, 24), dp(appContext, 13));

        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(Color.parseColor("#6366f1"));
        btnBg.setCornerRadius(dp(appContext, 12));
        returnButton.setBackground(btnBg);
        returnButton.setMinimumHeight(dp(appContext, 48));
        returnButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bringMainActivityToFront(appContext);
            }
        });

        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        card.addView(returnButton, btnParams);

        root.addView(card);
        return root;
    }

    private static void updateOverlaySubtitleText() {
        TextView view = subtitleTextView;
        if (view == null) return;
        String title = CallGuardState.activeTitle != null ? CallGuardState.activeTitle.trim() : "";
        String body = CallGuardState.activeBody != null ? CallGuardState.activeBody.trim() : "";
        if (!title.isEmpty() && !body.isEmpty()) {
            view.setText(title + "\n" + body);
            view.setVisibility(View.VISIBLE);
        } else if (!title.isEmpty()) {
            view.setText(title);
            view.setVisibility(View.VISIBLE);
        } else if (!body.isEmpty()) {
            view.setText(body);
            view.setVisibility(View.VISIBLE);
        } else {
            view.setText("برای ادامه و تکمیل مراحل تماس به FocusFlow بازگردید.");
            view.setVisibility(View.VISIBLE);
        }
    }

    public static boolean bringMainActivityToFront(Context context) {
        if (context == null) return false;
        Context appContext = context.getApplicationContext();

        Intent launchIntent = new Intent(appContext, MainActivity.class);
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        Bundle optionsBundle = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            );
            optionsBundle = opts.toBundle();
        }

        try {
            PendingIntent pendingIntent = PendingIntent.getActivity(
                appContext,
                1949,
                launchIntent,
                piFlags,
                optionsBundle
            );
            if (optionsBundle != null) {
                pendingIntent.send(appContext, 0, null, null, null, null, optionsBundle);
            } else {
                pendingIntent.send();
            }
            return true;
        } catch (Throwable err) {
            try {
                if (optionsBundle != null) {
                    appContext.startActivity(launchIntent, optionsBundle);
                } else {
                    appContext.startActivity(launchIntent);
                }
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private static void runOnMainThread(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
        } else {
            MAIN_HANDLER.post(runnable);
        }
    }

    private static int dp(Context context, int dpValue) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dpValue,
            context.getResources().getDisplayMetrics()
        ));
    }
}
