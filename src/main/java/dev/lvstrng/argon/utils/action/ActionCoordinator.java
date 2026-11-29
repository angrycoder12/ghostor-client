package dev.lvstrng.argon.utils.action;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.imixin.IKeyBinding;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.utils.InventoryUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.action.ActionArbiter.Entry;
import dev.lvstrng.argon.utils.rotation.Rotation;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;

/** Client-thread action ownership for automatic Ghostor modules. */
public final class ActionCoordinator {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final int PERSISTENT_FAILSAFE_TICKS = 200;
	private static final boolean DEBUG = Boolean.getBoolean("ghostor.action.debug");

	private final Minecraft mc = Minecraft.getInstance();
	private final ActionArbiter<RotationRequest> rotations = new ActionArbiter<>();
	private final ActionArbiter<AttackRequest> attacks = new ActionArbiter<>();
	private final ActionArbiter<UseRequest> uses = new ActionArbiter<>();
	private final ActionArbiter<HotbarRequest> hotbar = new ActionArbiter<>();
	private final ActionArbiter<MovementRequest> movementBase = new ActionArbiter<>();
	private final ActionArbiter<MovementRequest> movementModifiers = new ActionArbiter<>();
	private final EnumMap<InputKey, ActionArbiter<InputRequest>> inputs = new EnumMap<>(InputKey.class);

	private long tick;
	private final java.util.Set<Object> suspended = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
	private Entry<RotationRequest> lastVisibleRotation;
	private Object activeHotbarOwner;
	private net.minecraft.client.player.LocalPlayer hotbarPlayer;
	private int hotbarBaseline = -1;
	private int lastAppliedHotbarSlot = -1;
	private boolean restoreHotbarOnRelease = true;
	private final IdentityHashMap<Object, Long> yieldedHotbar = new IdentityHashMap<>();
	private net.minecraft.world.item.ItemStack heldUseStack;
	private net.minecraft.client.player.LocalPlayer heldUsePlayer;
	private Object activeUseOwner;
	private InteractionHand activeUseHand;
	private UseMode activeUseMode;
	private final IdentityHashMap<Object, Boolean> movementWinners = new IdentityHashMap<>();
	private final EnumMap<InputKey, Boolean> controlledInputs = new EnumMap<>(InputKey.class);

	public ActionCoordinator() {
		for (InputKey key : InputKey.values()) inputs.put(key, new ActionArbiter<>());
	}

	/** Starts a fresh request tick. Called once before Ghostor tick listeners. */
	public void beginTick() {
		assertClientThread();
		if (mc.player == null || mc.level == null || mc.player.isDeadOrDying()) {
			resetSession();
			tick++;
			return;
		}
		tick++;
		yieldedHotbar.values().removeIf(last -> last < tick - 1);
		detectExternalHotbarChange();
		purgeExpired();
	}

	/** Applies actions collected by tick listeners in dependency order. */
	public void commitTickActions() {
		assertClientThread();
		detectExternalHotbarChange();
		resolveActionClaims();
		applyHotbar();
		applyMovement();
		applyInputs();
		applyRotation(true);
		applyUse();
		applyAttack();
	}

	private static final int ROTATION = 1, SLOT = 2, USE = 4, ATTACK = 8;

	private void resolveActionClaims() {
		suspended.clear();
		if (rotations.isEmpty() && hotbar.isEmpty() && uses.isEmpty() && attacks.isEmpty()) return;
		var claims = new ActionArbiter.Claims();
		rotations.forEach(tick, this::ownerValid, e -> claims.offer(e, ROTATION, 0));
		boolean externalUse = mc.player != null && mc.player.isUsingItem() && !ownsHeldStack();
		hotbar.forEach(tick, this::ownerValid, e -> {
			claims.offer(e, SLOT, 0);
			if (externalUse && e.value().slot() != mc.player.getInventory().getSelectedSlot())
				claims.disallow(e.owner());
		});
		uses.forEach(tick, this::ownerValid, e -> {
			int deps = dependencies(e.value().requiresRotation(), e.value().requiresHotbar());
			claims.offer(e, USE, deps);
			if (externalUse) claims.disallow(e.owner());
		});
		attacks.forEach(tick, this::ownerValid, e -> {
			var request = e.value();
			claims.offer(e, ATTACK, dependencies(request.requiresRotation(), request.requiresHotbar()));
			if (request.target() != null && (mc.player == null || mc.level == null || mc.gameMode == null
					|| mc.gameMode.isSpectator() || request.target().level() != mc.level || request.target().isRemoved()
					|| !request.target().isAlive() || request.target() instanceof Player p && !WorldUtils.isValidCombatAttackTarget(p)))
				claims.disallow(e.owner());
		});
		claims.resolve(owner -> {
			if (!attacks.has(owner) && !uses.has(owner)) {
				// A standalone lease can resume when its higher-priority competitor releases.
				suspended.add(owner);
				return;
			}
			rotations.release(owner);
			hotbar.release(owner);
			uses.release(owner);
			attacks.release(owner);
		});
	}

	private static int dependencies(boolean rotation, boolean hotbar) {
		return (rotation ? ROTATION : 0) | (hotbar ? SLOT : 0);
	}

	/** Applies render/input requests without executing attacks or uses twice. */
	public void commitFrameActions() {
		assertClientThread();
		applyInputs();
		applyRotation(false);
	}

	public void requestRotation(Module owner, Rotation rotation, RotationMode mode, int priority,
			ActionLifetime lifetime, int durationTicks, String reason) {
		requestRotation(owner, rotation, mode, priority, lifetime, durationTicks, reason, null);
	}

	public void requestRotation(Module owner, Rotation rotation, RotationMode mode, int priority,
			ActionLifetime lifetime, int durationTicks, String reason, Runnable onApplied) {
		if (!canRequest(owner) || rotation == null || mode == null) return;
		rotations.request(owner, ownerKey(owner),
				new RotationRequest(rotation, mode, reason, onApplied), priority,
				expiresAt(lifetime, durationTicks));
	}

	public void requestAttack(Module owner, Entity target, int priority, String reason,
			boolean requiresRotation, boolean requiresHotbar, BooleanSupplier validator, Runnable action) {
		if (!canRequest(owner)) return;
		attacks.request(owner, ownerKey(owner),
				new AttackRequest(target, reason, requiresRotation, requiresHotbar, validator, action),
				priority, expiresAt(ActionLifetime.CURRENT_TICK, 1));
	}

	/** Reserves ATTACK without sending an attack, for example while emergency eating. */
	public void reserveAttack(Module owner, int priority, ActionLifetime lifetime, int durationTicks,
			String reason) {
		if (!canRequest(owner)) return;
		attacks.request(owner, ownerKey(owner),
				new AttackRequest(null, reason, false, false, () -> true, null), priority,
				expiresAt(lifetime, durationTicks));
	}

	public void requestUse(Module owner, InteractionHand hand, UseMode mode, int priority,
			ActionLifetime lifetime, int durationTicks, String reason, boolean requiresRotation,
			boolean requiresHotbar, BooleanSupplier action) {
		if (!canRequest(owner) || hand == null || mode == null || action == null) return;
		uses.request(owner, ownerKey(owner),
				new UseRequest(hand, mode, reason, requiresRotation, requiresHotbar, action), priority,
				expiresAt(lifetime, durationTicks));
	}

	public void requestHotbar(Module owner, int slot, int priority, ActionLifetime lifetime,
			int durationTicks, String reason) {
		requestHotbar(owner, slot, priority, lifetime, durationTicks, reason, null);
	}

	public void requestHotbar(Module owner, int slot, int priority, ActionLifetime lifetime,
			int durationTicks, String reason, Runnable onGranted) {
		requestHotbar(owner, slot, priority, lifetime, durationTicks, reason, true, onGranted);
	}

	public void requestHotbar(Module owner, int slot, int priority, ActionLifetime lifetime,
			int durationTicks, String reason, boolean restoreOnRelease, Runnable onGranted) {
		if (!canRequest(owner) || slot < 0 || slot > 8) return;
		if (yieldedHotbar.containsKey(owner)) {
			yieldedHotbar.put(owner, tick);
			return;
		}
		hotbar.request(owner, ownerKey(owner),
				new HotbarRequest(slot, reason, restoreOnRelease, onGranted), priority,
				expiresAt(lifetime, durationTicks));
	}

	public void requestMovement(Module owner, MovementMode mode, int priority,
			ActionLifetime lifetime, int durationTicks, String reason, Runnable action,
			Runnable onDenied) {
		if (!canRequest(owner) || mode == null || action == null) return;
		MovementRequest request = new MovementRequest(mode, reason, action, onDenied);
		(mode == MovementMode.EXCLUSIVE ? movementBase : movementModifiers).request(
				owner, ownerKey(owner), request, priority, expiresAt(lifetime, durationTicks));
	}

	public void requestInput(Module owner, InputKey key, boolean pressed, boolean suppressPhysical,
			int priority, ActionLifetime lifetime, int durationTicks, String reason) {
		if (!canRequest(owner) || key == null) return;
		inputs.get(key).request(owner, ownerKey(owner),
				new InputRequest(key, pressed, suppressPhysical, reason), priority,
				expiresAt(lifetime, durationTicks));
	}

	public void releaseInput(Object owner, InputKey key) {
		if (owner == null || key == null) return;
		inputs.get(key).release(owner);
		applyInputs();
	}

	public boolean isOwner(Module owner, ActionType type) {
		if (owner == null || type == null) return false;
		return switch (type) {
			case ROTATION -> owns(rotations.winner(tick, this::ownerValid, this::available), owner);
			case ATTACK -> owns(attacks.winner(tick, this::ownerValid), owner);
			case USE -> owns(uses.winner(tick, this::ownerValid), owner);
			case HOTBAR -> owns(hotbar.winner(tick, this::ownerValid, this::available), owner);
			case MOVEMENT -> movementWinners.containsKey(owner)
					|| owns(movementBase.winner(tick, this::ownerValid), owner);
			case INPUT -> inputs.values().stream()
					.anyMatch(arbiter -> owns(arbiter.winner(tick, this::ownerValid), owner));
			case PACKET_DELAY -> false;
		};
	}

	public RotationRequest winningRotation() {
		Entry<RotationRequest> winner = rotations.winner(tick, this::ownerValid, this::available);
		return winner == null ? null : winner.value();
	}

	public Object rotationOwner() {
		Entry<RotationRequest> winner = rotations.winner(tick, this::ownerValid, this::available);
		return winner == null ? null : winner.owner();
	}

	public void release(Object owner, ActionType type) {
		if (owner == null || type == null) return;
		switch (type) {
			case ROTATION -> rotations.release(owner);
			case ATTACK -> attacks.release(owner);
			case USE -> uses.release(owner);
			case HOTBAR -> hotbar.release(owner);
			case MOVEMENT -> {
				movementBase.release(owner);
				movementModifiers.release(owner);
				movementWinners.remove(owner);
			}
			case INPUT -> inputs.values().forEach(arbiter -> arbiter.release(owner));
			case PACKET_DELAY -> { }
		}
		if (type == ActionType.HOTBAR && activeHotbarOwner == owner) restoreHotbarBaseline();
		if (type == ActionType.USE && activeUseOwner == owner) stopActiveUse();
		if (type == ActionType.INPUT) applyInputs();
	}

	public void releaseAll(Object owner) {
		if (owner == null) return;
		rotations.release(owner);
		attacks.release(owner);
		uses.release(owner);
		hotbar.release(owner);
		movementBase.release(owner);
		movementModifiers.release(owner);
		movementWinners.remove(owner);
		inputs.values().forEach(arbiter -> arbiter.release(owner));
		if (activeUseOwner == owner) stopActiveUse();
		if (activeHotbarOwner == owner) restoreHotbarBaseline();
		yieldedHotbar.remove(owner);
		applyInputs();
		debug("released all actions for " + ownerKey(owner));
	}

	/** Drops every world/session-bound lease and restores physical input safely. */
	public void resetSession() {
		suspended.clear();
		lastVisibleRotation = null;
		yieldedHotbar.clear();
		rotations.clear();
		attacks.clear();
		uses.clear();
		hotbar.clear();
		movementBase.clear();
		movementModifiers.clear();
		inputs.values().forEach(ActionArbiter::clear);
		movementWinners.clear();
		stopActiveUse();
		restoreHotbarBaseline();
		restoreAllInputs();
		tick = 0L;
	}

	private void applyRotation(boolean sendSilent) {
		Entry<RotationRequest> winner = rotations.winner(tick, this::ownerValid, this::available);
		if (winner == null || mc.player == null) return;
		Rotation rotation = winner.value().rotation();
		if (winner.value().mode() == RotationMode.VISIBLE) {
			if (lastVisibleRotation == winner) return;
			lastVisibleRotation = winner;
			mc.player.setYRot((float) rotation.yaw());
			mc.player.setXRot((float) rotation.pitch());
		} else if (!sendSilent) {
			return;
		} else if (mc.player.connection != null) {
			mc.player.connection.send(new ServerboundMovePlayerPacket.Rot(
					(float) rotation.yaw(), (float) rotation.pitch(), mc.player.onGround(),
					mc.player.horizontalCollision));
			if (Argon.INSTANCE != null && Argon.INSTANCE.rotatorManager != null)
				Argon.INSTANCE.rotatorManager.setServerRotation(rotation);
		}
		if (winner.value().onApplied() != null) winner.value().onApplied().run();
	}

	private void applyAttack() {
		for (int attempts = 0; attempts < 8; attempts++) {
			Entry<AttackRequest> winner = attacks.winner(tick, this::ownerValid);
			if (winner == null) return;
			AttackRequest request = winner.value();
			if (!attackValid(request) || !dependenciesOwned(winner.owner(),
					request.requiresRotation(), request.requiresHotbar())) {
				attacks.release(winner.owner());
				continue;
			}
			if (request.action() != null) {
				try {
					request.action().run();
				} finally {
					attacks.release(winner.owner());
				}
			}
			debugWinner(ActionType.ATTACK, winner.owner(), winner.priority(), request.reason());
			return;
		}
	}

	private boolean attackValid(AttackRequest request) {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.player.isDeadOrDying()) return false;
		Entity target = request.target();
		if (target != null && !WorldUtils.canAttack(target)) return false;
		return request.validator() == null || request.validator().getAsBoolean();
	}

	private void applyUse() {
		for (int attempts = 0; attempts < 8; attempts++) {
			Entry<UseRequest> winner = uses.winner(tick, this::ownerValid);
			if (winner == null) {
				stopActiveUse();
				return;
			}
			UseRequest request = winner.value();
			if (!dependenciesOwned(winner.owner(), request.requiresRotation(), request.requiresHotbar())) {
				uses.release(winner.owner());
				continue;
			}
			if (activeUseOwner != null && (activeUseOwner != winner.owner() || activeUseMode != request.mode()
					|| activeUseHand != request.hand() || !ownsHeldStack())) stopActiveUse();
			if (request.mode() == UseMode.HOLD) {
				if (activeUseOwner == null) {
					if (mc.player.isUsingItem() || !request.action().getAsBoolean() || !mc.player.isUsingItem()
							|| mc.player.getUsedItemHand() != request.hand()) {
						uses.release(winner.owner());
						return;
					}
					activeUseOwner = winner.owner();
					activeUseMode = request.mode();
					activeUseHand = request.hand();
					heldUsePlayer = mc.player;
					heldUseStack = mc.player.getUseItem();
				}
				mc.options.keyUse.setDown(true);
			} else {
				try {
					request.action().getAsBoolean();
				} finally {
					uses.release(winner.owner());
				}
			}
			debugWinner(ActionType.USE, winner.owner(), winner.priority(), request.reason());
			return;
		}
	}

	private void applyHotbar() {
		if (mc.player == null || mc.gameMode == null) {
			clearHotbarTracking();
			return;
		}
		detectExternalHotbarChange();
		Entry<HotbarRequest> winner = hotbar.winner(tick, this::ownerValid, this::available);
		if (winner == null) {
			restoreHotbarBaseline();
			return;
		}
		int slot = winner.value().slot();
		if (slot < 0 || slot > 8) {
			hotbar.release(winner.owner());
			applyHotbar();
			return;
		}
		if (activeHotbarOwner == null) {
			hotbarPlayer = mc.player;
			hotbarBaseline = mc.player.getInventory().getSelectedSlot();
		}
		boolean newlyGranted = activeHotbarOwner != winner.owner() || lastAppliedHotbarSlot != slot;
		if (mc.player.getInventory().getSelectedSlot() != slot) InventoryUtils.setInvSlot(slot);
		activeHotbarOwner = winner.owner();
		lastAppliedHotbarSlot = slot;
		restoreHotbarOnRelease = winner.value().restoreOnRelease();
		if (newlyGranted && winner.value().onGranted() != null) winner.value().onGranted().run();
		debugWinner(ActionType.HOTBAR, winner.owner(), winner.priority(), winner.value().reason());
	}

	private void detectExternalHotbarChange() {
		if (activeHotbarOwner == null || mc.player == null || lastAppliedHotbarSlot < 0) return;
		if (hotbarPlayer != mc.player) {
			hotbar.release(activeHotbarOwner);
			clearHotbarTracking();
			return;
		}
		int selected = mc.player.getInventory().getSelectedSlot();
		if (selected != lastAppliedHotbarSlot) {
			yieldedHotbar.put(activeHotbarOwner, tick);
			hotbar.release(activeHotbarOwner);
			if (activeUseOwner == activeHotbarOwner) stopActiveUse();
			clearHotbarTracking();
		}
	}

	private void restoreHotbarBaseline() {
		if (hotbarPlayer == mc.player && shouldRestoreHotbar(restoreHotbarOnRelease, activeHotbarOwner != null,
				hotbarBaseline, lastAppliedHotbarSlot,
				mc.player == null ? -1 : mc.player.getInventory().getSelectedSlot())
				&& mc.gameMode != null) {
			InventoryUtils.setInvSlot(hotbarBaseline);
		}
		clearHotbarTracking();
	}

	private void clearHotbarTracking() {
		hotbarPlayer = null;
		activeHotbarOwner = null;
		hotbarBaseline = -1;
		lastAppliedHotbarSlot = -1;
		restoreHotbarOnRelease = true;
	}

	private void applyMovement() {
		movementWinners.clear();
		List<Entry<MovementRequest>> baseRequests = movementBase.ordered(tick, this::ownerValid);
		Entry<MovementRequest> base = baseRequests.isEmpty() ? null : baseRequests.getFirst();
		if (base != null) {
			movementWinners.put(base.owner(), Boolean.TRUE);
			base.value().action().run();
			debugWinner(ActionType.MOVEMENT, base.owner(), base.priority(), base.value().reason());
		}
		for (Entry<MovementRequest> request : baseRequests) {
			if (base != null && request.owner() == base.owner()) continue;
			if (request.value().onDenied() != null) request.value().onDenied().run();
		}
		for (Entry<MovementRequest> modifier : movementModifiers.ordered(tick, this::ownerValid)) {
			movementWinners.put(modifier.owner(), Boolean.TRUE);
			modifier.value().action().run();
		}
	}

	private void applyInputs() {
		if (mc.options == null) return;
		for (InputKey key : InputKey.values()) {
			Entry<InputRequest> winner = inputs.get(key).winner(tick, this::ownerValid);
			KeyMapping mapping = mapping(key);
			if (mapping == null) continue;
			if (winner == null) {
				if (controlledInputs.remove(key) != null) ((IKeyBinding) mapping).resetPressed();
				continue;
			}
			InputRequest request = winner.value();
			boolean physical = ((IKeyBinding) mapping).isActuallyPressed();
			mapping.setDown(combineInput(request.pressed(), physical, request.suppressPhysical()));
			controlledInputs.put(key, Boolean.TRUE);
		}
	}

	private void restoreAllInputs() {
		if (mc.options != null) {
			for (InputKey key : controlledInputs.keySet()) {
				KeyMapping mapping = mapping(key);
				if (mapping != null) ((IKeyBinding) mapping).resetPressed();
			}
		}
		controlledInputs.clear();
	}

	public boolean isHoldingUse(Object owner) {
		return activeUseOwner == owner && ownsHeldStack();
	}

	private boolean ownsHeldStack() {
		return heldUsePlayer != null && heldUsePlayer == mc.player && mc.player.isUsingItem()
				&& mc.player.getUsedItemHand() == activeUseHand && mc.player.getUseItem() == heldUseStack;
	}

	private void stopActiveUse() {
		if (activeUseOwner == null) return;
		boolean physical = mc.options != null && ((IKeyBinding) mc.options.keyUse).isActuallyPressed();
		if (!physical && mc.gameMode != null && ownsHeldStack()) mc.gameMode.releaseUsingItem(mc.player);
		if (mc.options != null) mc.options.keyUse.setDown(physical);
		activeUseOwner = null;
		activeUseHand = null;
		activeUseMode = null;
		heldUseStack = null;
		heldUsePlayer = null;
	}

	private boolean dependenciesOwned(Object owner, boolean rotation, boolean selectedHotbar) {
		if (rotation) {
			Entry<RotationRequest> winner = rotations.winner(tick, this::ownerValid, this::available);
			if (!owns(winner, owner)) return false;
		}
		if (selectedHotbar) {
			Entry<HotbarRequest> winner = hotbar.winner(tick, this::ownerValid, this::available);
			if (!owns(winner, owner) || activeHotbarOwner != owner) return false;
		}
		return true;
	}

	private void purgeExpired() {
		rotations.winner(tick, this::ownerValid, this::available);
		attacks.winner(tick, this::ownerValid);
		uses.winner(tick, this::ownerValid);
		hotbar.winner(tick, this::ownerValid, this::available);
		movementBase.winner(tick, this::ownerValid);
		movementModifiers.winner(tick, this::ownerValid);
		inputs.values().forEach(arbiter -> arbiter.winner(tick, this::ownerValid));
	}

	private long expiresAt(ActionLifetime lifetime, int durationTicks) {
		return switch (lifetime) {
			case CURRENT_TICK -> tick + 1L;
			case TIMED -> tick + Math.max(1, durationTicks);
			case UNTIL_RELEASED -> tick + Math.max(1, durationTicks > 0
					? durationTicks : PERSISTENT_FAILSAFE_TICKS);
		};
	}

	private boolean canRequest(Module owner) {
		return owner != null && owner.isEnabled() && !owner.isClientDisabled()
				&& mc.player != null && mc.level != null && !mc.player.isDeadOrDying();
	}

	private boolean available(Object owner) {
		return !suspended.contains(owner);
	}

	private boolean ownerValid(Object owner) {
		return !(owner instanceof Module module) || module.isEnabled() && !module.isClientDisabled();
	}

	private String ownerKey(Object owner) {
		if (owner instanceof Module module) {
			return module.getClass().getName() + ':' + module.getName();
		}
		return owner.getClass().getName() + '@' + Integer.toHexString(System.identityHashCode(owner));
	}

	private static boolean owns(Entry<?> entry, Object owner) {
		return entry != null && entry.owner() == owner;
	}

	static boolean combineInput(boolean requested, boolean physical, boolean suppressPhysical) {
		return suppressPhysical ? requested : requested || physical;
	}

	static boolean shouldRestoreHotbar(boolean restore, boolean activeOwner, int baseline,
			int lastApplied, int current) {
		return restore && activeOwner && baseline >= 0 && baseline < 9 && lastApplied >= 0
				&& current == lastApplied && baseline != lastApplied;
	}

	private KeyMapping mapping(InputKey key) {
		return switch (key) {
			case ATTACK -> mc.options.keyAttack;
			case USE -> mc.options.keyUse;
			case FORWARD -> mc.options.keyUp;
			case BACKWARD -> mc.options.keyDown;
			case LEFT -> mc.options.keyLeft;
			case RIGHT -> mc.options.keyRight;
			case JUMP -> mc.options.keyJump;
			case SNEAK -> mc.options.keyShift;
			case SPRINT -> mc.options.keySprint;
		};
	}

	private void assertClientThread() {
		if (mc != null && !mc.isSameThread()) {
			throw new IllegalStateException("ActionCoordinator must run on Minecraft's client thread");
		}
	}

	private void debugWinner(ActionType type, Object owner, int priority, String reason) {
		if (DEBUG) LOGGER.debug("Ghostor action {} winner={} priority={} reason={}",
				type, ownerKey(owner), priority, reason);
	}

	private void debug(String message) {
		if (DEBUG) LOGGER.debug("Ghostor action: {}", message);
	}

	public enum RotationMode { VISIBLE, SILENT }
	public enum UseMode { SINGLE, HOLD }
	public enum MovementMode { EXCLUSIVE, MODIFIER }
	public enum InputKey { ATTACK, USE, FORWARD, BACKWARD, LEFT, RIGHT, JUMP, SNEAK, SPRINT }

	public record RotationRequest(Rotation rotation, RotationMode mode, String reason, Runnable onApplied) {}
	private record AttackRequest(Entity target, String reason, boolean requiresRotation,
			boolean requiresHotbar, BooleanSupplier validator, Runnable action) {}
	private record UseRequest(InteractionHand hand, UseMode mode, String reason,
			boolean requiresRotation, boolean requiresHotbar, BooleanSupplier action) {}
	private record HotbarRequest(int slot, String reason, boolean restoreOnRelease, Runnable onGranted) {}
	private record MovementRequest(MovementMode mode, String reason, Runnable action, Runnable onDenied) {}
	private record InputRequest(InputKey key, boolean pressed, boolean suppressPhysical, String reason) {}
}
