import { registerPlugin } from "@capacitor/core";
import { isAndroidNativeCallRuntime } from "./callScenarios";

interface StayFocusedNativePlugin {
  getElapsedRealtimeMs: () => Promise<{ elapsedMs?: number }>;
  canDrawOverlays: () => Promise<{ granted?: boolean }>;
  openOverlaySettings: () => Promise<{ opened?: boolean }>;
  bringAppToFront: () => Promise<{ launched?: boolean; reason?: string }>;
  startLock: (options: {
    title?: string;
    body?: string;
  }) => Promise<{ started?: boolean; reason?: string }>;
  stopLock: () => Promise<{ stopped?: boolean }>;
  startCallForegroundService: (options: {
    title?: string;
    body?: string;
  }) => Promise<{ started?: boolean; reason?: string }>;
  stopCallForegroundService: () => Promise<{ stopped?: boolean }>;
}

const StayFocusedNative = registerPlugin<StayFocusedNativePlugin>("StayFocused");

export async function getNativeElapsedRealtimeMs(): Promise<number | null> {
  if (!isAndroidNativeCallRuntime()) return null;
  try {
    const res = await StayFocusedNative.getElapsedRealtimeMs();
    if (typeof res?.elapsedMs === "number" && Number.isFinite(res.elapsedMs) && res.elapsedMs > 0) {
      return res.elapsedMs;
    }
    return null;
  } catch {
    return null;
  }
}

export async function canDrawOverlaysNative(): Promise<boolean> {
  if (!isAndroidNativeCallRuntime()) return false;
  try {
    const res = await StayFocusedNative.canDrawOverlays();
    return Boolean(res?.granted);
  } catch {
    return false;
  }
}

export async function openOverlaySettingsNative(): Promise<boolean> {
  if (!isAndroidNativeCallRuntime()) return false;
  try {
    const res = await StayFocusedNative.openOverlaySettings();
    return Boolean(res?.opened);
  } catch {
    return false;
  }
}

export async function bringAppToFrontNative(): Promise<boolean> {
  if (!isAndroidNativeCallRuntime()) return false;
  try {
    const res = await StayFocusedNative.bringAppToFront();
    return Boolean(res?.launched);
  } catch {
    return false;
  }
}

export async function startStayFocusedServiceNative(
  title: string,
  body: string
): Promise<boolean> {
  if (!isAndroidNativeCallRuntime()) return false;
  try {
    const res = await StayFocusedNative.startLock({ title, body });
    return Boolean(res?.started);
  } catch {
    try {
      const fallback = await StayFocusedNative.startCallForegroundService({ title, body });
      return Boolean(fallback?.started);
    } catch {
      return false;
    }
  }
}

export async function stopStayFocusedServiceNative(): Promise<void> {
  if (!isAndroidNativeCallRuntime()) return;
  try {
    await StayFocusedNative.stopLock();
  } catch {
    try {
      await StayFocusedNative.stopCallForegroundService();
    } catch {
      // ignore if unavailable
    }
  }
}

export const startCallGuardLockNative = startStayFocusedServiceNative;
export const stopCallGuardLockNative = stopStayFocusedServiceNative;
