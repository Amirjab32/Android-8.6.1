import test from "node:test";
import assert from "node:assert/strict";
import {
  CallScenarioStore,
  HabitStore,
  TaskStore,
  WeekdayIndex,
} from "./store";
import {
  advanceCallTimerProgress,
  computeRemainingCallTimerSec,
  evaluateDueCalls,
  findNextPendingStepIndex,
  formatLocalIsoDate,
  getActiveCallSessionSync,
  getCallRuntimeMeta,
  getProtectedCallIds,
  isCallIdProtectedByActiveSession,
  isCallScheduledForDate,
  resolveCallExecutionPlan,
  completeCallStepLinkedItem,
  snoozeActiveCallSession,
  finishActiveCallSession,
  saveActiveCallSession,
  startManualCallPreview,
  getAllowedViewsForActiveCall,
} from "./callScenarios";

function createMockLocalStorage() {
  const store = new Map<string, string>();
  return {
    get length() {
      return store.size;
    },
    key(index: number) {
      return Array.from(store.keys())[index] ?? null;
    },
    getItem(key: string) {
      return store.has(key) ? store.get(key)! : null;
    },
    setItem(key: string, value: string) {
      store.set(key, String(value));
    },
    removeItem(key: string) {
      store.delete(key);
    },
    clear() {
      store.clear();
    },
  };
}

function resetStorage() {
  (globalThis as any).localStorage = createMockLocalStorage();
}

function makeLocalDate(year: number, month1: number, day: number, hour: number, minute: number): Date {
  return new Date(year, month1 - 1, day, hour, minute, 0, 0);
}

test("isCallScheduledForDate handles daily, weekdays, specific_date, and orphan-safe habit_sync", () => {
  resetStorage();

  // 2026-12-12 is Saturday (weekday 6)
  const sat = "2026-12-12";
  const sun = "2026-12-13";
  const habit = HabitStore.create({
    name: "تمرین زبان",
    color: "#6366f1",
    completed_dates: [],
    target_weekdays: [6, 1] as WeekdayIndex[],
    schedule_history: [{ effective_from: "2026-12-01", weekdays: [6, 1] }],
  });

  const daily = CallScenarioStore.create({
    title: "روزانه",
    enabled: true,
    trigger_mode: "morning_on_open",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "s1", text: "قدم اول", step_type: "confirm" }],
  });
  assert.equal(isCallScheduledForDate(daily, sat, [habit]), true);
  assert.equal(isCallScheduledForDate(daily, sun, [habit]), true);

  const weekdaysCall = CallScenarioStore.create({
    title: "روزهای خاص هفته",
    enabled: true,
    trigger_mode: "scheduled",
    time: "08:00",
    schedule_type: "weekdays",
    weekdays: [0, 3], // Sunday & Wednesday
    allow_snooze: false,
    snooze_minutes: 5,
    steps: [{ id: "s1", text: "قدم اول", step_type: "confirm" }],
  });
  assert.equal(isCallScheduledForDate(weekdaysCall, sat, [habit]), false);
  assert.equal(isCallScheduledForDate(weekdaysCall, sun, [habit]), true);

  const specific = CallScenarioStore.create({
    title: "روز هشتم",
    enabled: true,
    trigger_mode: "scheduled",
    time: "09:00",
    schedule_type: "specific_date",
    target_date: sun,
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "s1", text: "بررسی AI", step_type: "guided_views" }],
  });
  assert.equal(isCallScheduledForDate(specific, sat, [habit]), false);
  assert.equal(isCallScheduledForDate(specific, sun, [habit]), true);

  const habitSynced = CallScenarioStore.create({
    title: "سینک با عادت",
    enabled: true,
    trigger_mode: "scheduled",
    time: "18:00",
    schedule_type: "habit_sync",
    linked_habit_id: habit.id,
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "s1", text: "مرور", step_type: "confirm" }],
  });
  assert.equal(isCallScheduledForDate(habitSynced, sat, [habit]), true);
  assert.equal(isCallScheduledForDate(habitSynced, sun, [habit]), false);

  // Orphan habit_id must not crash and must return false
  assert.equal(isCallScheduledForDate(habitSynced, sat, []), false);
});

test("resolveCallExecutionPlan, findNextPendingStepIndex, and completeCallStepLinkedItem skip completed steps and auto-complete cleanly", () => {
  resetStorage();
  const today = "2026-12-12";

  const doneHabit = HabitStore.create({
    name: "سیر صبح",
    color: "#10b981",
    completed_dates: [today],
  });
  const pendingHabit = HabitStore.create({
    name: "مطالعه کتاب",
    color: "#6366f1",
    completed_dates: [],
  });
  const pendingTask = TaskStore.create({
    title: "مرور درس ۱",
    priority: "high",
    scheduled_date: today,
    status: "todo",
    kanban_column: "todo",
    elapsed_seconds: 0,
    timer_started_at: null,
    timeline_slot: null,
    timeline_date: null,
    intervals: [],
    activity_id: null,
  });

  const scenario = CallScenarioStore.create({
    title: "روتین صبح",
    enabled: true,
    trigger_mode: "morning_on_open",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [
      { id: "st_done", text: "سیر بخور", step_type: "confirm", linked_habit_id: doneHabit.id },
      {
        id: "st_timer",
        text: "۱۵ دقیقه کتاب بخون",
        step_type: "timer",
        duration_minutes: 15,
        linked_habit_id: pendingHabit.id,
        auto_complete_linked: true,
      },
      {
        id: "st_task",
        text: "مرور درس",
        step_type: "confirm",
        linked_task_id: pendingTask.id,
        auto_complete_linked: false,
      },
      {
        id: "st_orphan",
        text: "مرحله با لینک حذف‌شده",
        step_type: "confirm",
        linked_habit_id: "nonexistent-habit",
        linked_task_id: "nonexistent-task",
        auto_complete_linked: true,
      },
    ],
  });

  const plan = resolveCallExecutionPlan(scenario, today, TaskStore.list(), HabitStore.list());
  assert.deepEqual(plan.skippedStepIds, ["st_done"]);
  assert.equal(plan.firstPendingIndex, 1);
  assert.equal(plan.shouldTriggerCall, true);

  // Completing step 1 ticks pendingHabit because auto_complete_linked=true
  const res1 = completeCallStepLinkedItem(scenario.steps[1], today);
  assert.deepEqual(res1, { habitCompleted: true, taskCompleted: false });
  assert.ok(HabitStore.list().find((h) => h.id === pendingHabit.id)!.completed_dates.includes(today));

  // Step 2 has auto_complete_linked=false -> task stays todo
  const res2 = completeCallStepLinkedItem(scenario.steps[2], today);
  assert.deepEqual(res2, { habitCompleted: false, taskCompleted: false });
  assert.equal(TaskStore.list().find((t) => t.id === pendingTask.id)!.status, "todo");

  // Orphan links do not crash
  const resOrphan = completeCallStepLinkedItem(scenario.steps[3], today);
  assert.deepEqual(resOrphan, { habitCompleted: false, taskCompleted: false });

  // Mark pendingTask done manually and verify findNextPendingStepIndex skips it
  TaskStore.update(pendingTask.id, { status: "done", kanban_column: "done" });
  const next = findNextPendingStepIndex(
    scenario,
    1,
    plan.skippedStepIds,
    today,
    TaskStore.list(),
    HabitStore.list()
  );
  assert.equal(next.nextIndex, 3);
  assert.ok(next.skippedIds.includes("st_task"));

  // If all steps are completed today, call does not trigger at all
  const allDoneScenario = CallScenarioStore.create({
    title: "همه انجام‌شده",
    enabled: true,
    trigger_mode: "morning_on_open",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "only", text: "کار تمام", step_type: "confirm", linked_task_id: pendingTask.id }],
  });
  const emptyPlan = resolveCallExecutionPlan(allDoneScenario, today, TaskStore.list(), HabitStore.list());
  assert.equal(emptyPlan.shouldTriggerCall, false);
});

test("computeRemainingCallTimerSec preserves accurate countdown across app close and restart", () => {
  const startedAt = 1_700_000_000_000;
  // 15 minutes = 900s; after 5m 20s (320s), 580s must remain
  const rem = computeRemainingCallTimerSec(
    { timerStartedAt: startedAt, timerTargetSec: 900 },
    startedAt + 320_000
  );
  assert.equal(rem, 580);

  // Never goes negative after deadline
  assert.equal(
    computeRemainingCallTimerSec({ timerStartedAt: startedAt, timerTargetSec: 900 }, startedAt + 1_200_000),
    0
  );
});

test("evaluateDueCalls blocks auto-trigger on web, enforces morning start time, deduplicates, queues concurrent calls, and honors snooze rules", () => {
  resetStorage();

  const morning = CallScenarioStore.create({
    title: "تماس صبح",
    enabled: true,
    trigger_mode: "morning_on_open",
    time: "07:00",
    schedule_type: "daily",
    allow_snooze: false,
    snooze_minutes: 10,
    allowed_views: ["ai", "planner"],
    steps: [{ id: "m1", text: "کاپشن بپوش", step_type: "confirm" }],
  });

  const timed1 = CallScenarioStore.create({
    title: "تماس اول ساعت ۸",
    enabled: true,
    trigger_mode: "scheduled",
    time: "08:00",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "t1", text: "شروع کار", step_type: "confirm" }],
  });

  const timed2 = CallScenarioStore.create({
    title: "تماس دوم ساعت ۸",
    enabled: true,
    trigger_mode: "scheduled",
    time: "08:00",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 5,
    steps: [{ id: "t2", text: "بررسی برنامه", step_type: "guided_views" }],
  });

  const morningAt8 = makeLocalDate(2026, 12, 12, 8, 2);

  // Without forceNative (web environment), evaluateDueCalls MUST NEVER auto-trigger
  assert.equal(evaluateDueCalls(morningAt8), null);
  assert.equal(getActiveCallSessionSync(), null);

  // Before morning start time (06:30 < 07:00), morning call does not fire even on Android
  const earlyAt630 = makeLocalDate(2026, 12, 12, 6, 30);
  assert.equal(evaluateDueCalls(earlyAt630, { forceNative: true }), null);

  // At 08:02 on Android, all 3 are due: first starts and remaining 2 enter queue
  const session = evaluateDueCalls(morningAt8, { forceNative: true });
  assert.ok(session);
  assert.equal(session.callId, morning.id);
  assert.deepEqual(session.queue, [timed1.id, timed2.id]);
  assert.equal(session.stepStatus, "ringing");

  // Morning call has allow_snooze=false -> snooze must be blocked
  assert.equal(snoozeActiveCallSession(10), null);
  assert.equal(getActiveCallSessionSync()?.callId, morning.id);

  // guided_views helper respects scenario.allowed_views when stepStatus === "guided_views"
  saveActiveCallSession({ ...session, stepStatus: "guided_views" });
  assert.deepEqual(getAllowedViewsForActiveCall(getActiveCallSessionSync(), morning), ["ai", "planner"]);

  // Finishing morning call immediately advances to timed1 with timed2 still queued
  const secondSession = finishActiveCallSession();
  assert.ok(secondSession);
  assert.equal(secondSession.callId, timed1.id);
  assert.deepEqual(secondSession.queue, [timed2.id]);

  // Deduplication: re-evaluating at 08:02 must not re-fire any already-fired scenario
  const reEvaluated = evaluateDueCalls(morningAt8, { forceNative: true });
  assert.equal(reEvaluated?.callId, timed1.id);
  assert.deepEqual(reEvaluated?.queue, [timed2.id]);

  // Snoozing timed1 advances immediately to queued timed2 while storing snoozedUntil in meta
  const snoozeRes = snoozeActiveCallSession(10);
  assert.ok(snoozeRes?.snoozedUntil);
  assert.ok(getCallRuntimeMeta().snoozedUntilByCallId[timed1.id] > Date.now() - 1000);
  assert.equal(getActiveCallSessionSync()?.callId, timed2.id);

  // Finishing timed2 leaves no active call until timed1 snooze expires
  assert.equal(finishActiveCallSession(), null);
  assert.equal(getActiveCallSessionSync(), null);

  // 11 minutes later (snooze expired), timed1 rings again via evaluateDueCalls
  const futureAfterSnooze = new Date(snoozeRes!.snoozedUntil + 60_000);
  const woken = evaluateDueCalls(futureAfterSnooze, { forceNative: true });
  assert.ok(woken);
  assert.equal(woken.callId, timed1.id);
  assert.equal(woken.dateStr, formatLocalIsoDate(futureAfterSnooze));
});

test("morning_on_open is never marked completed until finished and preview/orphan-snooze stay locked", () => {
  resetStorage();

  const morning = CallScenarioStore.create({
    title: "روتین اجباری صبح",
    enabled: true,
    trigger_mode: "morning_on_open",
    time: "06:00",
    schedule_type: "daily",
    allow_snooze: false,
    snooze_minutes: 10,
    steps: [
      { id: "s1", text: "مرحله ۱", step_type: "confirm" },
      { id: "s2", text: "مرحله ۲", step_type: "confirm" },
    ],
  });

  const morningAt9 = makeLocalDate(2026, 12, 12, 9, 0);
  const s1 = evaluateDueCalls(morningAt9, { forceNative: true });
  assert.ok(s1);
  assert.equal(s1.callId, morning.id);

  // Starting a manual test preview while a real call is active must be rejected
  assert.equal(startManualCallPreview(morning.id), null);

  // Simulate incomplete interruption (session cleared without finishing): must NOT be in completedTodayByCallId
  assert.equal(getCallRuntimeMeta().completedTodayByCallId[morning.id], undefined);
  saveActiveCallSession(null);

  // Re-evaluating later on the same morning must re-trigger morning_on_open
  const morningAt915 = makeLocalDate(2026, 12, 12, 9, 15);
  const retriggered = evaluateDueCalls(morningAt915, { forceNative: true });
  assert.ok(retriggered);
  assert.equal(retriggered.callId, morning.id);

  // Orphan scenario snooze must be rejected (never silently bypasses)
  CallScenarioStore.delete(morning.id);
  assert.equal(snoozeActiveCallSession(10), null);
  assert.equal(getActiveCallSessionSync()?.callId, morning.id);

  // Restore scenario and finish properly -> completedTodayByCallId is set and no longer re-triggers today
  const recreated = CallScenarioStore.create({
    title: "دوم",
    enabled: true,
    trigger_mode: "morning_on_open",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 5,
    steps: [{ id: "x1", text: "تایید", step_type: "confirm" }],
  });
  saveActiveCallSession({
    callId: recreated.id,
    currentStepIndex: 0,
    skippedStepIds: [],
    stepStatus: "active_step",
    dateStr: formatLocalIsoDate(morningAt915),
    startedAt: morningAt915.getTime(),
  });
  finishActiveCallSession();
  assert.equal(getCallRuntimeMeta().completedTodayByCallId[recreated.id], formatLocalIsoDate(morningAt915));
  assert.equal(evaluateDueCalls(morningAt915, { forceNative: true }), null);
});

test("advanceCallTimerProgress and computeRemainingCallTimerSec resist backward/forward clock manipulation and survive reboot", () => {
  const startWall = 1_700_000_000_000;
  const startRt = 500_000;

  let session = {
    callId: "c1",
    currentStepIndex: 0,
    skippedStepIds: [],
    stepStatus: "timer_running" as const,
    timerStartedAt: startWall,
    timerTargetSec: 600,
    timerElapsedSec: 0,
    timerLastWallAt: startWall,
    timerBaselineElapsedSec: 0,
    timerElapsedRealtimeAtStart: startRt,
    dateStr: "2026-12-12",
    startedAt: startWall,
  };

  // Advance 120s normally via elapsedRealtime -> 480s remaining
  session = advanceCallTimerProgress(session, startWall + 120_000, {
    currentElapsedRealtimeMs: startRt + 120_000,
  }) as typeof session;
  assert.equal(session.timerElapsedSec, 120);
  assert.equal(
    computeRemainingCallTimerSec(session, startWall + 120_000, startRt + 120_000),
    480
  );

  // User sets system wall clock FORWARD by 2 hours, while elapsedRealtime only moved +130s
  const jumpedWallForward = startWall + 7_200_000;
  const remOnForwardTamper = computeRemainingCallTimerSec(
    session,
    jumpedWallForward,
    startRt + 130_000
  );
  assert.equal(remOnForwardTamper, 470);

  // User sets system wall clock BACKWARD by 3 hours -> saved progress and timerLastWallAt never shrink
  const jumpedWallBackward = startWall - 10_800_000;
  const afterBack = advanceCallTimerProgress(session, jumpedWallBackward, {
    monotonicElapsedSec: 120,
  });
  assert.equal(afterBack.timerElapsedSec, 120);
  assert.equal(afterBack.timerLastWallAt, startWall + 120_000);
  assert.equal(computeRemainingCallTimerSec(afterBack, jumpedWallBackward), 480);

  // Device reboots (elapsedRealtime resets below rtStart, e.g. 40_000 < 500_000) after 200s real wall time
  const remAfterReboot = computeRemainingCallTimerSec(
    afterBack,
    startWall + 320_000,
    40_000
  );
  assert.equal(remAfterReboot, 280);
});

test("getProtectedCallIds protects active, queued, and snoozed calls while ignoring previews", () => {
  resetStorage();
  const c1 = CallScenarioStore.create({
    title: "فعال",
    enabled: true,
    trigger_mode: "scheduled",
    time: "08:00",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "1", text: "قدم", step_type: "confirm" }],
  });
  const c2 = CallScenarioStore.create({
    title: "در صف",
    enabled: true,
    trigger_mode: "scheduled",
    time: "08:00",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "2", text: "قدم", step_type: "confirm" }],
  });
  const c3 = CallScenarioStore.create({
    title: "آزاد",
    enabled: true,
    trigger_mode: "scheduled",
    time: "18:00",
    schedule_type: "daily",
    allow_snooze: true,
    snooze_minutes: 10,
    steps: [{ id: "3", text: "قدم", step_type: "confirm" }],
  });

  const morningAt8 = makeLocalDate(2026, 12, 12, 8, 5);
  evaluateDueCalls(morningAt8, { forceNative: true });
  const ids = getProtectedCallIds();
  assert.equal(ids.has(c1.id), true);
  assert.equal(ids.has(c2.id), true);
  assert.equal(ids.has(c3.id), false);

  // Snooze c1 -> advances to c2, yet c1 stays protected while snoozed
  snoozeActiveCallSession(10);
  assert.equal(isCallIdProtectedByActiveSession(c1.id), true);
  assert.equal(isCallIdProtectedByActiveSession(c2.id), true);
  assert.equal(isCallIdProtectedByActiveSession(c3.id), false);

  // Preview session never locks scenario
  finishActiveCallSession();
  saveActiveCallSession({
    callId: c3.id,
    isPreview: true,
    currentStepIndex: 0,
    skippedStepIds: [],
    stepStatus: "guided_views",
    dateStr: "2026-12-12",
    startedAt: Date.now(),
  });
  assert.equal(isCallIdProtectedByActiveSession(c3.id), false);
});
