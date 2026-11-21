package com.ravi.batterylock

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

data class PersistedCommitment(
    val mustChargeUntilTarget: Boolean = false,
    val targetLevel: Int = 0,
    val sessionTargetSatisfied: Boolean = false,
    val lastAchievedTarget: Int = 0
)

data class CommitmentTransition(
    val next: PersistedCommitment,
    val justAchievedTarget: Int = 0
)

data class BatterySnapshot(
    val level: Int,
    val isCharging: Boolean,
    val isBatteryFull: Boolean,
    val mustChargeUntilTarget: Boolean,
    val targetLevel: Int,
    val sessionTargetSatisfied: Boolean,
    val lastAchievedTarget: Int
) {
    val shouldLockScreen: Boolean
        get() = mustChargeUntilTarget && !isCharging

    val effectiveTarget: Int
        get() = if (targetLevel > 0) targetLevel else BatteryLockState.MIN_TARGET_THRESHOLD

    val achievedTargetToDisplay: Int
        get() = if (!mustChargeUntilTarget && isCharging && sessionTargetSatisfied) {
            lastAchievedTarget
        } else {
            0
        }
}

object BatteryLockState {
    const val LOW_THRESHOLD = 20
    const val MIN_TARGET_THRESHOLD = 50
    const val MIN_CHARGE_GAIN = 20
    const val MAX_TARGET_THRESHOLD = 80
    const val FREE_PLUG_IN_THRESHOLD = 80

    private const val PREFS_NAME = "battery_lock_prefs"
    private const val KEY_MUST_CHARGE_TO_TARGET = "must_charge_to_target"
    private const val KEY_TARGET_LEVEL = "target_level"
    private const val KEY_SESSION_TARGET_SATISFIED = "session_target_satisfied"
    private const val KEY_LAST_ACHIEVED_TARGET = "last_achieved_target"

    const val ACTION_HANDOFF_TO_CHARGELOCK = "com.ravi.batterylock.HANDOFF_TO_CHARGELOCK"
    const val ACTION_UNLOCK_REACHED_TARGET = "com.ravi.batterylock.UNLOCK_REACHED_TARGET"
    const val ACTION_REQUEST_TARGET_SYNC = "com.ravi.batterylock.REQUEST_TARGET_SYNC"

    const val CHARGELOCK_PACKAGE = "com.ravi.chargelock"
    const val CHARGELOCK_ACTION_OPEN_LOCK = "com.ravi.chargelock.OPEN_LOCK"
    const val CHARGELOCK_ACTION_SYNC_TARGET = "com.ravi.chargelock.SYNC_TARGET"

    const val EXTRA_MUST_CHARGE = "must_charge"
    const val EXTRA_TARGET_LEVEL = "target_level"
    const val EXTRA_ACHIEVED_TARGET = "achieved_target"

    fun computeDynamicTarget(startLevel: Int): Int {
        return (startLevel + MIN_CHARGE_GAIN)
            .coerceAtLeast(MIN_TARGET_THRESHOLD)
            .coerceAtMost(MAX_TARGET_THRESHOLD)
    }

    /**
     * Pure state transition function for the anti-yo-yo dynamic charge commitment state machine.
     *
     * Rules:
     * 1. When a commitment is active, its original [targetLevel] stays immutable until fulfilled
     *    (re-plugging never bumps it; draining battery never lowers it).
     * 2. Commitment clears when `level >= targetLevel` OR `isBatteryFull == true` (safe for
     *    hardware Battery Protection / Conservation Mode). If still charging when cleared,
     *    [sessionTargetSatisfied] stays true for the remainder of that plug-in session so
     *    subsequent +1% ticks do not trigger a brand-new commitment.
     * 3. When unplugged (`!isCharging`), [sessionTargetSatisfied] and [lastAchievedTarget] reset.
     * 4. When no commitment is active (and not full):
     *    - Dropping to `<= 20%` triggers commitment to `50%`.
     *    - Plugging in at `< 80%` (strict second 0) triggers commitment to `min(80, max(50, level + 20))`.
     *    - Plugging in at `>= 80%` is the free zone (marks session satisfied so weak-charger 80->79%
     *      fluctuations do not falsely lock).
     */
    fun computeNextState(
        previous: PersistedCommitment,
        level: Int,
        isCharging: Boolean,
        isBatteryFull: Boolean
    ): CommitmentTransition {
        val normalizedTarget = if (previous.mustChargeUntilTarget) {
            if (previous.targetLevel in MIN_TARGET_THRESHOLD..MAX_TARGET_THRESHOLD) {
                previous.targetLevel
            } else {
                MIN_TARGET_THRESHOLD
            }
        } else {
            0
        }

        // Case 1: Active commitment already exists
        if (previous.mustChargeUntilTarget) {
            if (isBatteryFull || level >= normalizedTarget) {
                val achieved = if (level >= normalizedTarget) normalizedTarget else level
                return CommitmentTransition(
                    next = PersistedCommitment(
                        mustChargeUntilTarget = false,
                        targetLevel = 0,
                        sessionTargetSatisfied = isCharging,
                        lastAchievedTarget = if (isCharging) achieved else 0
                    ),
                    justAchievedTarget = achieved
                )
            }
            // Still under target: keep original target locked
            return CommitmentTransition(
                next = PersistedCommitment(
                    mustChargeUntilTarget = true,
                    targetLevel = normalizedTarget,
                    sessionTargetSatisfied = false,
                    lastAchievedTarget = 0
                )
            )
        }

        // Case 2: No active commitment
        if (!isCharging) {
            // Unplugged: end any previous satisfied charging session
            if (!isBatteryFull && level <= LOW_THRESHOLD) {
                return CommitmentTransition(
                    next = PersistedCommitment(
                        mustChargeUntilTarget = true,
                        targetLevel = MIN_TARGET_THRESHOLD,
                        sessionTargetSatisfied = false,
                        lastAchievedTarget = 0
                    )
                )
            }
            return CommitmentTransition(
                next = PersistedCommitment(
                    mustChargeUntilTarget = false,
                    targetLevel = 0,
                    sessionTargetSatisfied = false,
                    lastAchievedTarget = 0
                )
            )
        }

        // Charging with no active commitment:
        // If this charging session already met its commitment (or started in >= 80% free zone),
        // keep it free until unplugged.
        if (previous.sessionTargetSatisfied) {
            return CommitmentTransition(next = previous)
        }

        // Hardware reports FULL (e.g. Protect Battery / Conservation Mode): never lock
        if (isBatteryFull) {
            return CommitmentTransition(
                next = PersistedCommitment(
                    mustChargeUntilTarget = false,
                    targetLevel = 0,
                    sessionTargetSatisfied = true,
                    lastAchievedTarget = 0
                )
            )
        }

        // Low battery <= 20% while charging
        if (level <= LOW_THRESHOLD) {
            return CommitmentTransition(
                next = PersistedCommitment(
                    mustChargeUntilTarget = true,
                    targetLevel = MIN_TARGET_THRESHOLD,
                    sessionTargetSatisfied = false,
                    lastAchievedTarget = 0
                )
            )
        }

        // Strict plug-in below 80% -> dynamic target min(80, max(50, level + 20))
        if (level < FREE_PLUG_IN_THRESHOLD) {
            return CommitmentTransition(
                next = PersistedCommitment(
                    mustChargeUntilTarget = true,
                    targetLevel = computeDynamicTarget(level),
                    sessionTargetSatisfied = false,
                    lastAchievedTarget = 0
                )
            )
        }

        // Plugged in at >= 80% (free zone)
        return CommitmentTransition(
            next = PersistedCommitment(
                mustChargeUntilTarget = false,
                targetLevel = 0,
                sessionTargetSatisfied = true,
                lastAchievedTarget = 0
            )
        )
    }

    private fun prefs(context: Context) =
        context.applicationContext
            .createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readPersisted(context: Context): PersistedCommitment {
        val sp = prefs(context)
        val mustCharge = sp.getBoolean(KEY_MUST_CHARGE_TO_TARGET, false)
        val storedTarget = sp.getInt(KEY_TARGET_LEVEL, 0)
        val normalizedTarget = if (mustCharge) {
            if (storedTarget in MIN_TARGET_THRESHOLD..MAX_TARGET_THRESHOLD) {
                storedTarget
            } else {
                MIN_TARGET_THRESHOLD
            }
        } else {
            0
        }
        return PersistedCommitment(
            mustChargeUntilTarget = mustCharge,
            targetLevel = normalizedTarget,
            sessionTargetSatisfied = sp.getBoolean(KEY_SESSION_TARGET_SATISFIED, false),
            lastAchievedTarget = sp.getInt(KEY_LAST_ACHIEVED_TARGET, 0)
        )
    }

    private fun writePersisted(context: Context, state: PersistedCommitment) {
        prefs(context).edit()
            .putBoolean(KEY_MUST_CHARGE_TO_TARGET, state.mustChargeUntilTarget)
            .putInt(KEY_TARGET_LEVEL, state.targetLevel)
            .putBoolean(KEY_SESSION_TARGET_SATISFIED, state.sessionTargetSatisfied)
            .putInt(KEY_LAST_ACHIEVED_TARGET, state.lastAchievedTarget)
            .apply()
    }

    fun clearCommitment(context: Context) {
        writePersisted(context, PersistedCommitment())
    }

    fun buildSyncTargetIntent(snapshot: BatterySnapshot): Intent {
        return Intent(CHARGELOCK_ACTION_SYNC_TARGET).apply {
            setPackage(CHARGELOCK_PACKAGE)
            putExtra(EXTRA_MUST_CHARGE, snapshot.mustChargeUntilTarget)
            putExtra(EXTRA_TARGET_LEVEL, snapshot.targetLevel)
            putExtra(EXTRA_ACHIEVED_TARGET, snapshot.achievedTargetToDisplay)
        }
    }

    fun buildClearSyncIntent(): Intent {
        return Intent(CHARGELOCK_ACTION_SYNC_TARGET).apply {
            setPackage(CHARGELOCK_PACKAGE)
            putExtra(EXTRA_MUST_CHARGE, false)
            putExtra(EXTRA_TARGET_LEVEL, 0)
            putExtra(EXTRA_ACHIEVED_TARGET, 0)
        }
    }

    fun evaluateAndUpdate(
        context: Context,
        batteryIntent: Intent? = null,
        forceDisconnectedOverride: Boolean = false,
        forceConnectedOverride: Boolean = false
    ): BatterySnapshot {
        val stickyIntent = batteryIntent ?: context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )

        val previous = readPersisted(context)

        val rawLevel = stickyIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = stickyIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val hasValidLevel = rawLevel >= 0 && scale > 0

        val status = stickyIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = stickyIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isBatteryFull = !forceDisconnectedOverride && status == BatteryManager.BATTERY_STATUS_FULL
        val isCharging = when {
            forceDisconnectedOverride -> false
            forceConnectedOverride -> true
            else -> status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
        }

        // Guard against missing/invalid sticky battery intent (e.g., early direct boot):
        // preserve existing commitment state instead of falsely defaulting to 100%.
        if (!hasValidLevel) {
            return BatterySnapshot(
                level = -1,
                isCharging = isCharging,
                isBatteryFull = isBatteryFull,
                mustChargeUntilTarget = previous.mustChargeUntilTarget,
                targetLevel = previous.targetLevel,
                sessionTargetSatisfied = previous.sessionTargetSatisfied,
                lastAchievedTarget = previous.lastAchievedTarget
            )
        }

        val level = ((rawLevel * 100f) / scale).toInt().coerceIn(0, 100)
        val transition = computeNextState(
            previous = previous,
            level = level,
            isCharging = isCharging,
            isBatteryFull = isBatteryFull
        )

        if (transition.next != previous) {
            writePersisted(context, transition.next)
        }

        return BatterySnapshot(
            level = level,
            isCharging = isCharging,
            isBatteryFull = isBatteryFull,
            mustChargeUntilTarget = transition.next.mustChargeUntilTarget,
            targetLevel = transition.next.targetLevel,
            sessionTargetSatisfied = transition.next.sessionTargetSatisfied,
            lastAchievedTarget = transition.next.lastAchievedTarget
        )
    }
}
