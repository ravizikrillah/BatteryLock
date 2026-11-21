package com.ravi.batterylock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryLockStateTest {

    @Test
    fun computeDynamicTarget_followsFormulaAndCaps() {
        assertEquals(50, BatteryLockState.computeDynamicTarget(10))
        assertEquals(50, BatteryLockState.computeDynamicTarget(20))
        assertEquals(50, BatteryLockState.computeDynamicTarget(21))
        assertEquals(50, BatteryLockState.computeDynamicTarget(30))
        assertEquals(51, BatteryLockState.computeDynamicTarget(31))
        assertEquals(55, BatteryLockState.computeDynamicTarget(35))
        assertEquals(68, BatteryLockState.computeDynamicTarget(48))
        assertEquals(70, BatteryLockState.computeDynamicTarget(50))
        assertEquals(80, BatteryLockState.computeDynamicTarget(60))
        assertEquals(80, BatteryLockState.computeDynamicTarget(65))
        assertEquals(80, BatteryLockState.computeDynamicTarget(79))
    }

    @Test
    fun antiYoYo_plugInAt21_locksUntil50_andEnforcesOnEarlyUnplug() {
        // 1. Kid plugs in at 21% to dodge the 20% floor
        val plugIn = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 21,
            isCharging = true,
            isBatteryFull = false
        )
        assertTrue(plugIn.next.mustChargeUntilTarget)
        assertEquals(50, plugIn.next.targetLevel)
        assertFalse(plugIn.next.sessionTargetSatisfied)

        // 2. Kid tries to unplug at 26%
        val earlyUnplug = BatteryLockState.computeNextState(
            previous = plugIn.next,
            level = 26,
            isCharging = false,
            isBatteryFull = false
        )
        assertTrue(earlyUnplug.next.mustChargeUntilTarget)
        assertEquals(50, earlyUnplug.next.targetLevel)
    }

    @Test
    fun antiYoYoShift_plugInAt48_locksUntil68_not50() {
        val plugIn = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 48,
            isCharging = true,
            isBatteryFull = false
        )
        assertTrue(plugIn.next.mustChargeUntilTarget)
        assertEquals(68, plugIn.next.targetLevel)

        // Unplugging at 52% still locks because target is 68%
        val unplug52 = BatteryLockState.computeNextState(
            previous = plugIn.next,
            level = 52,
            isCharging = false,
            isBatteryFull = false
        )
        assertTrue(unplug52.next.mustChargeUntilTarget)
        assertEquals(68, unplug52.next.targetLevel)
    }

    @Test
    fun lockedTarget_staysImmutableOnReplugAndOnDrain() {
        // Plug in at 21% -> target 50%
        val start = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 21,
            isCharging = true,
            isBatteryFull = false
        ).next

        // Loose cable unplugs at 40% then replugs at 40% -> target MUST stay 50% (not 60%)
        val unplugged40 = BatteryLockState.computeNextState(start, 40, isCharging = false, isBatteryFull = false).next
        val replugged40 = BatteryLockState.computeNextState(unplugged40, 40, isCharging = true, isBatteryFull = false).next
        assertTrue(replugged40.mustChargeUntilTarget)
        assertEquals(50, replugged40.targetLevel)

        // Plug in at 48% -> target 68%, unplug at 50%, drain down to 18% -> target MUST stay 68% (cannot lower to 50%)
        val start68 = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 48,
            isCharging = true,
            isBatteryFull = false
        ).next
        val drained18 = BatteryLockState.computeNextState(start68, 18, isCharging = false, isBatteryFull = false).next
        assertTrue(drained18.mustChargeUntilTarget)
        assertEquals(68, drained18.targetLevel)
    }

    @Test
    fun reachingTarget_staysSatisfiedWhileStillPlugged_andDoesNotRetriggerAt69() {
        val committed = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 48,
            isCharging = true,
            isBatteryFull = false
        ).next
        assertEquals(68, committed.targetLevel)

        // Reaches 68% while plugged
        val reached = BatteryLockState.computeNextState(committed, 68, isCharging = true, isBatteryFull = false)
        assertFalse(reached.next.mustChargeUntilTarget)
        assertEquals(0, reached.next.targetLevel)
        assertTrue(reached.next.sessionTargetSatisfied)
        assertEquals(68, reached.next.lastAchievedTarget)
        assertEquals(68, reached.justAchievedTarget)

        // Continues charging to 69% and 75% on the SAME plug-in session -> MUST NOT lock again!
        val at69 = BatteryLockState.computeNextState(reached.next, 69, isCharging = true, isBatteryFull = false).next
        assertFalse(at69.mustChargeUntilTarget)
        assertTrue(at69.sessionTargetSatisfied)
        assertEquals(68, at69.lastAchievedTarget)

        // Unplugs at 75% -> session resets cleanly
        val unplugged = BatteryLockState.computeNextState(at69, 75, isCharging = false, isBatteryFull = false).next
        assertFalse(unplugged.mustChargeUntilTarget)
        assertFalse(unplugged.sessionTargetSatisfied)
        assertEquals(0, unplugged.lastAchievedTarget)

        // Later plugs in again at 62% -> brand-new session triggers target 80%
        val newSession = BatteryLockState.computeNextState(unplugged, 62, isCharging = true, isBatteryFull = false).next
        assertTrue(newSession.mustChargeUntilTarget)
        assertEquals(80, newSession.targetLevel)
    }

    @Test
    fun plugInAt80OrAbove_isFreeZone() {
        val plug80 = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 80,
            isCharging = true,
            isBatteryFull = false
        ).next
        assertFalse(plug80.mustChargeUntilTarget)
        assertEquals(0, plug80.targetLevel)
        assertTrue(plug80.sessionTargetSatisfied)

        // Weak charger fluctuation 80 -> 79 while still plugged does not falsely lock
        val dip79 = BatteryLockState.computeNextState(plug80, 79, isCharging = true, isBatteryFull = false).next
        assertFalse(dip79.mustChargeUntilTarget)
    }

    @Test
    fun lowBatteryUnplugged_locksUntil50() {
        val low20 = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 20,
            isCharging = false,
            isBatteryFull = false
        ).next
        assertTrue(low20.mustChargeUntilTarget)
        assertEquals(50, low20.targetLevel)
    }

    @Test
    fun batteryProtectionFullStatus_releasesCommitmentEvenBelowTarget() {
        // Committed to 80% (plugged at 65%), device Conservation Mode reports FULL at 75%
        val committed = BatteryLockState.computeNextState(
            previous = PersistedCommitment(),
            level = 65,
            isCharging = true,
            isBatteryFull = false
        ).next
        assertEquals(80, committed.targetLevel)

        val fullAt75 = BatteryLockState.computeNextState(
            previous = committed,
            level = 75,
            isCharging = true,
            isBatteryFull = true
        )
        assertFalse(fullAt75.next.mustChargeUntilTarget)
        assertTrue(fullAt75.next.sessionTargetSatisfied)
        assertEquals(75, fullAt75.next.lastAchievedTarget)
        assertEquals(75, fullAt75.justAchievedTarget)
    }

    @Test
    fun legacyPersistedStateWithoutTargetLevel_defaultsTo50() {
        val legacy = PersistedCommitment(
            mustChargeUntilTarget = true,
            targetLevel = 0
        )
        val at40 = BatteryLockState.computeNextState(legacy, 40, isCharging = false, isBatteryFull = false).next
        assertTrue(at40.mustChargeUntilTarget)
        assertEquals(50, at40.targetLevel)

        val at50 = BatteryLockState.computeNextState(legacy, 50, isCharging = true, isBatteryFull = false).next
        assertFalse(at50.mustChargeUntilTarget)
        assertEquals(50, at50.lastAchievedTarget)
    }
}
