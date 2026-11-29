package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.imixin.IKeyBinding;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.action.ActionCoordinator.InputKey;
import dev.lvstrng.argon.utils.action.ActionCoordinator.RotationMode;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.rotation.Rotation;
import net.minecraft.client.KeyMapping;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public final class AntiAFK extends Module implements TickListener, WorldStateResettable {
	private static final long ACTION_HOLD_MILLIS = 500L;

	private final NumberSetting delay = new NumberSetting(
			EncryptedString.of("Delay (s)"), 5, 300, 30, 1);
	private final ModeSetting<Action> action = new ModeSetting<>(
			EncryptedString.of("Action"), Action.Jump, Action.class);
	private final BooleanSetting rotate = new BooleanSetting(
			EncryptedString.of("Rotate"), true);

	private InputKey heldKey;
	private long nextActionAt;
	private long releaseAt;

	public AntiAFK() {
		super(EncryptedString.of("Anti-AFK"),
				EncryptedString.of("Prevents AFK detection using automatic actions"),
				-1,
				Category.MISC);
		addSettings(delay, action, rotate);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		releaseAction();
		resetDelay();
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		releaseAction();
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		releaseAction();
		// A reconnect or dimension load should start a fresh inactivity window,
		// not trigger an action immediately on the first tick in the new world.
		resetDelay();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gui.screen() != null) {
			releaseAction();
			resetDelay();
			return;
		}

		long now = System.currentTimeMillis();
		if (isPlayerActive()) {
			releaseAction();
			resetDelay();
			return;
		}

		if (heldKey != null) {
			if (now >= releaseAt) {
				releaseAction();
				resetDelay();
			}
			return;
		}

		if (now < nextActionAt) {
			return;
		}

		heldKey = switch (action.getMode()) {
			case Jump -> InputKey.JUMP;
			case Forward -> InputKey.FORWARD;
			case Backward -> InputKey.BACKWARD;
			case Strafe -> mc.player.tickCount % 2 == 0 ? InputKey.RIGHT : InputKey.LEFT;
		};
		Argon.INSTANCE.getActionCoordinator().requestInput(this, heldKey, true, false,
				ActionPriorities.BACKGROUND, ActionLifetime.UNTIL_RELEASED, 40,
				"AntiAFK periodic input");
		if (rotate.getValue()) {
			Argon.INSTANCE.getActionCoordinator().requestRotation(this,
					new Rotation(mc.player.getYRot()
							+ (mc.player.tickCount % 2 == 0 ? 15.0F : -15.0F), mc.player.getXRot()),
					RotationMode.VISIBLE, ActionPriorities.BACKGROUND,
					ActionLifetime.CURRENT_TICK, 1, "AntiAFK periodic turn");
		}
		releaseAt = now + ACTION_HOLD_MILLIS;
	}

	private boolean isPlayerActive() {
		Vec3 movement = mc.player.getDeltaMovement();
		if (movement.x != 0.0D || movement.y != 0.0D || movement.z != 0.0D) {
			return true;
		}

		if (isPhysicallyDown(mc.options.keyUp) || isPhysicallyDown(mc.options.keyDown)
				|| isPhysicallyDown(mc.options.keyLeft) || isPhysicallyDown(mc.options.keyRight)
				|| isPhysicallyDown(mc.options.keyJump) || isPhysicallyDown(mc.options.keyShift)
				|| isPhysicallyDown(mc.options.keySprint)) {
			return true;
		}

		long window = mc.getWindow().handle();
		return GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
				|| GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS
				|| GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_MIDDLE) == GLFW.GLFW_PRESS;
	}

	private static boolean isPhysicallyDown(KeyMapping key) {
		return ((IKeyBinding) key).isActuallyPressed();
	}

	private void releaseAction() {
		if (heldKey != null) {
			Argon.INSTANCE.getActionCoordinator().releaseInput(this, heldKey);
			heldKey = null;
		}
		releaseAt = 0L;
	}

	private void resetDelay() {
		nextActionAt = System.currentTimeMillis() + delay.getValueLong() * 1000L;
	}

	public enum Action {
		Jump,
		Forward,
		Backward,
		Strafe
	}
}
