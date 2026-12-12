package com.focusflow.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

public class StayFocusedCallService extends Service {

    public static final String ACTION_START = "com.focusflow.app.ACTION_START_CALL_SERVICE";
    public static final String ACTION_STOP = "com.focusflow.app.ACTION_STOP_CALL_SERVICE";
    public static final String EXTRA_LOCK_GEN = "extra_lock_gen";
    public static final String EXTRA_TITLE = "extra_call_title";
    public static final String EXTRA_BODY = "extra_call_body";

    private static final String LEGACY_CHANNEL_ID = "focusflow_call_fgs_channel";
    private static final String CHANNEL_ID = "focusflow_call_fgs_silent";
    private static final String CALL_TRIGGER_CHANNEL_ID = "focusflow_call_enforcer";
    private static final int NOTIFICATION_ID = 1949999001;
    private static final int CALL_NOTIFICATION_ID_MIN = 1950000000;
    private static final int LEGACY_URGENT_RETURN_NOTIF_ID = 1990000000;

    private static final String STATIC_FGS_TITLE = "FocusFlow — تماس صوتی فعال";
    private static final String STATIC_FGS_BODY = "حالت تمرکز فعال است";

    private static final long WATCHDOG_INTERVAL_MS = 800L;
    private static final long AUTO_RELAUNCH_COOLDOWN_MS = 2000L;

    private static volatile boolean serviceRunning = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long lastAutoBringToFrontMs = 0L;
    private boolean watchdogActive = false;
    private boolean foregroundStarted = false;

    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (!watchdogActive || !CallGuardState.isCallLocked) {
                watchdogActive = false;
                StayFocusedOverlayManager.hideOverlay(getApplicationContext());
                if (!CallGuardState.isCallLocked) {
                    stopServiceCleanly();
                }
                return;
            }

            if (!CallGuardState.isMainUiVisible) {
                StayFocusedOverlayManager.showOverlay(getApplicationContext());
                long nowRt = SystemClock.elapsedRealtime();
                if (nowRt - lastAutoBringToFrontMs >= AUTO_RELAUNCH_COOLDOWN_MS) {
                    lastAutoBringToFrontMs = nowRt;
                    StayFocusedOverlayManager.bringMainActivityToFront(getApplicationContext());
                }
            } else {
                StayFocusedOverlayManager.hideOverlay(getApplicationContext());
            }

            mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS);
        }
    };

    public static boolean isRunning() {
        return serviceRunning;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            CallGuardState.isCallLocked = false;
            stopServiceCleanly();
            return START_NOT_STICKY;
        }

        long intentGen = intent != null ? intent.getLongExtra(EXTRA_LOCK_GEN, -1L) : -1L;
        boolean staleIntent = intent != null && intentGen != -1L && intentGen != CallGuardState.lockGeneration;

        if (!CallGuardState.isCallLocked || staleIntent) {
            if (intent != null
                && ACTION_START.equals(intent.getAction())
                && !foregroundStarted
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    ensureChannel(getApplicationContext());
                    startForegroundCompat(buildStaticNotification());
                    foregroundStarted = true;
                } catch (Throwable ignored) {}
            }
            stopServiceCleanly();
            return START_NOT_STICKY;
        }

        if (!foregroundStarted) {
            try {
                ensureChannel(getApplicationContext());
                Notification notification = buildStaticNotification();
                startForegroundCompat(notification);
                foregroundStarted = true;
                serviceRunning = true;
            } catch (Throwable ignored) {
                stopServiceCleanly();
                return START_NOT_STICKY;
            }
        } else {
            serviceRunning = true;
        }

        if (!CallGuardState.isMainUiVisible) {
            StayFocusedOverlayManager.enforceIfLocked(getApplicationContext());
        } else {
            StayFocusedOverlayManager.hideOverlay(getApplicationContext());
        }
        startWatchdog();

        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        CallGuardState.isCallLocked = false;
        serviceRunning = false;
        foregroundStarted = false;
        stopWatchdog();
        StayFocusedOverlayManager.hideOverlay(getApplicationContext());
        stopForegroundCompat();
        cancelServiceNotifications(this);
        super.onDestroy();
    }

    private void startWatchdog() {
        if (watchdogActive) return;
        watchdogActive = true;
        mainHandler.removeCallbacks(watchdogRunnable);
        mainHandler.postDelayed(watchdogRunnable, WATCHDOG_INTERVAL_MS);
    }

    private void stopWatchdog() {
        watchdogActive = false;
        mainHandler.removeCallbacks(watchdogRunnable);
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {}
    }

    private void stopServiceCleanly() {
        serviceRunning = false;
        foregroundStarted = false;
        stopWatchdog();
        StayFocusedOverlayManager.hideOverlay(getApplicationContext());
        stopForegroundCompat();
        cancelServiceNotifications(this);
        stopSelf();
    }

    private static void ensureChannel(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            if (nm.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                nm.deleteNotificationChannel(LEGACY_CHANNEL_ID);
            }
        } catch (Throwable ignored) {}
        NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
        if (existing == null) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "محافظت تماس فعال (بی‌صدا)",
                NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("سرویس پس‌زمینه بی‌صدا برای نگهداری قفل تماس فعال");
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setVibrationPattern(null);
            ch.enableLights(false);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            nm.createNotificationChannel(ch);
        }
    }

    @SuppressWarnings("deprecation")
    private Notification buildStaticNotification() {
        Intent launchIntent = new Intent(this, MainActivity.class);
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
        );

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            piFlags
        );

        int iconRes = getApplicationInfo().icon;
        if (iconRes == 0) {
            iconRes = android.R.drawable.ic_lock_idle_alarm;
        }

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
            builder.setPriority(Notification.PRIORITY_LOW);
            builder.setSound(null);
            builder.setVibrate(null);
        }

        builder
            .setContentTitle(STATIC_FGS_TITLE)
            .setContentText(STATIC_FGS_BODY)
            .setSmallIcon(iconRes)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setContentIntent(pendingIntent);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            builder.setCategory(Notification.CATEGORY_SERVICE);
            builder.setVisibility(Notification.VISIBILITY_PRIVATE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSilent(true);
        }

        Notification notification = builder.build();
        notification.flags &= ~(Notification.FLAG_NO_CLEAR | Notification.FLAG_INSISTENT);
        return notification;
    }

    public static void cancelServiceNotifications(Context context) {
        cancelInternal(context, false);
    }

    public static void cancelAllCallNotifications(Context context) {
        cancelInternal(context, true);
    }

    private static void cancelInternal(Context context, boolean includeScheduledCallNotifications) {
        if (context == null) return;
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            nm.cancel(NOTIFICATION_ID);
            nm.cancel(LEGACY_URGENT_RETURN_NOTIF_ID);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                StatusBarNotification[] active = nm.getActiveNotifications();
                if (active != null) {
                    for (StatusBarNotification sbn : active) {
                        if (sbn == null) continue;
                        int id = sbn.getId();
                        Notification n = sbn.getNotification();
                        String chId = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && n != null
                            ? n.getChannelId()
                            : null;
                        boolean isServiceNotif = id == NOTIFICATION_ID
                            || id == LEGACY_URGENT_RETURN_NOTIF_ID
                            || LEGACY_CHANNEL_ID.equals(chId)
                            || CHANNEL_ID.equals(chId);
                        boolean isCallTriggerNotif = includeScheduledCallNotifications
                            && (id >= CALL_NOTIFICATION_ID_MIN || CALL_TRIGGER_CHANNEL_ID.equals(chId));
                        if (isServiceNotif || isCallTriggerNotif) {
                            if (sbn.getTag() != null) {
                                nm.cancel(sbn.getTag(), id);
                            } else {
                                nm.cancel(id);
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
