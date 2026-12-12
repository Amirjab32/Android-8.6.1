package com.focusflow.app;

public final class CallGuardState {

    public static volatile boolean isCallLocked = false;
    public static volatile boolean isMainUiVisible = false;
    public static volatile long lockGeneration = 0L;
    public static volatile String activeTitle = "تماس صوتی فعال FocusFlow";
    public static volatile String activeBody = "برای ادامه و تکمیل مراحل تماس به برنامه بازگردید.";

    private CallGuardState() {}
}
