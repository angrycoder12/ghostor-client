package dev.lvstrng.argon.utils.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

final class ActionArbiterTest {
	@Test
	void returnsOnlyRequest() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object owner = new Object();
		arbiter.request(owner, "one", "value", 40, 2);

		assertSame(owner, arbiter.winner(1, ignored -> true).owner());
		assertEquals("value", arbiter.winner(1, ignored -> true).value());
	}

	@Test
	void higherPriorityWinsRegardlessOfInsertionOrder() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object low = new Object();
		Object high = new Object();
		arbiter.request(low, "low", "low", 10, 4);
		arbiter.request(high, "high", "high", 90, 4);

		assertSame(high, arbiter.winner(1, ignored -> true).owner());
	}

	@Test
	void equalPrioritiesUseStableOwnerKey() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object zOwner = new Object();
		Object aOwner = new Object();
		arbiter.request(zOwner, "zeta", "z", 50, 5);
		arbiter.request(aOwner, "alpha", "a", 50, 5);

		assertSame(aOwner, arbiter.winner(1, ignored -> true).owner());
	}

	@Test
	void requestExpiresAtBoundary() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object owner = new Object();
		arbiter.request(owner, "owner", "value", 50, 3);

		assertSame(owner, arbiter.winner(2, ignored -> true).owner());
		assertNull(arbiter.winner(3, ignored -> true));
	}

	@Test
	void releaseRemovesOwner() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object owner = new Object();
		arbiter.request(owner, "owner", "value", 50, 3);
		arbiter.release(owner);

		assertNull(arbiter.winner(1, ignored -> true));
	}

	@Test
	void invalidOwnerIsPurgedAndNextRequestResumes() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object first = new Object();
		Object second = new Object();
		AtomicBoolean firstValid = new AtomicBoolean(true);
		arbiter.request(first, "first", "first", 80, 10);
		arbiter.request(second, "second", "second", 40, 10);

		assertSame(first, arbiter.winner(1, owner -> owner != first || firstValid.get()).owner());
		firstValid.set(false);
		assertSame(second, arbiter.winner(2, owner -> owner != first || firstValid.get()).owner());
	}

	@Test
	void higherPriorityLeaseCanEndAndRevealLowerPriorityLease() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object regular = new Object();
		Object emergency = new Object();
		arbiter.request(regular, "regular", "tool", 50, 20);
		arbiter.request(emergency, "emergency", "apple", 100, 20);
		assertSame(emergency, arbiter.winner(1, ignored -> true).owner());
		arbiter.release(emergency);
		assertSame(regular, arbiter.winner(2, ignored -> true).owner());
	}

	@Test
	void replacingOwnersRequestKeepsDeterministicTiePosition() {
		ActionArbiter<String> arbiter = new ActionArbiter<>();
		Object owner = new Object();
		arbiter.request(owner, "owner", "first", 50, 4);
		arbiter.request(owner, "owner", "second", 60, 5);
		assertEquals("second", arbiter.winner(1, ignored -> true).value());
	}

	@Test
	void deniedUseCannotTakeRotationFromAnIndependentOwner() {
		var claims = new ActionArbiter.Claims();
		var gap = new ActionArbiter.Entry<>("gap", "AutoGap", 0, 90, 4, 1);
		var pot = new ActionArbiter.Entry<>("pot", "AutoPot", 0, 90, 4, 2);
		var camera = new ActionArbiter.Entry<>("camera", "Camera", 0, 20, 4, 3);
		claims.offer(pot, 4, 3);
		claims.offer(pot, 1, 0);
		claims.offer(pot, 2, 0);
		claims.offer(gap, 2, 0);
		claims.offer(gap, 4, 2);
		claims.offer(camera, 1, 0);
		var denied = new java.util.ArrayList<>();
		claims.resolve(denied::add);
		assertEquals(java.util.List.of("pot"), denied);
	}

	@Test
	void missingSlotDeniesEveryPartOfRequest() {
		var claims = new ActionArbiter.Claims();
		var request = new ActionArbiter.Entry<>("owner", "owner", 0, 80, 3, 0);
		claims.offer(request, 1, 0);
		claims.offer(request, 8, 3);
		var denied = new java.util.ArrayList<>();
		claims.resolve(denied::add);
		assertEquals(java.util.List.of("owner"), denied);
	}

	@Test
	void suspendedStandaloneLeaseSurvivesUntilEligibleAgain() {
		var slots = new ActionArbiter<Integer>();
		slots.request("tool", "tool", 4, 50, 20);
		assertNull(slots.winner(1, owner -> true, owner -> false));
		assertEquals(4, slots.winner(2, owner -> true, owner -> true).value());
	}

	@Test
	void externalUsePreventsSlotAndRotationEvenAtEmergencyPriority() {
		var claims = new ActionArbiter.Claims();
		var pot = new ActionArbiter.Entry<>("pot", "AutoPot", 0, 96, 2, 0);
		claims.offer(pot, 1, 0);
		claims.offer(pot, 2, 0);
		claims.offer(pot, 4, 3);
		claims.disallow(pot.owner());
		var denied = new java.util.ArrayList<>();
		claims.resolve(denied::add);
		assertEquals(java.util.List.of("pot"), denied);
	}

	@Test
	void inputCombinationPreservesPhysicalStateUnlessExplicitlySuppressed() {
		assertTrue(ActionCoordinator.combineInput(false, true, false));
		assertTrue(ActionCoordinator.combineInput(true, false, false));
		assertFalse(ActionCoordinator.combineInput(false, true, true));
	}

	@Test
	void hotbarRestoreDoesNotOverrideManualSlotChange() {
		assertTrue(ActionCoordinator.shouldRestoreHotbar(true, true, 1, 4, 4));
		assertFalse(ActionCoordinator.shouldRestoreHotbar(true, true, 1, 4, 7));
		assertFalse(ActionCoordinator.shouldRestoreHotbar(false, true, 1, 4, 4));
	}
}
