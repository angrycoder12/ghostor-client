package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.event.events.EntityAttackListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.imixin.IKeyBinding;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.TimerUtils;
import dev.lvstrng.argon.utils.action.ActionCoordinator.InputKey;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;

public final class AutoWTap extends Module implements EntityAttackListener, TickListener, WorldStateResettable {
	private final MinMaxSetting delay = new MinMaxSetting(EncryptedString.of("Delay"), 0, 1000, 1,230, 270);
	private final BooleanSetting inAir = new BooleanSetting(EncryptedString.of("In Air"), false)
			.setDescription(EncryptedString.of("Whether it should W tap in air"));
	private final TimerUtils sprintTimer = new TimerUtils();
	private boolean holdingForward;
	private boolean sprinting;
	private int currentDelay;

	public AutoWTap() {
		super(EncryptedString.of("Auto WTap"),
				EncryptedString.of("Automatically W Taps for you so the opponent takes more knockback"),
				-1,
				Category.COMBAT);
		addSettings(delay, inAir);
	}

	@Override
	public void onEnable() {
		eventManager.add(EntityAttackListener.class, this);
		eventManager.add(TickListener.class, this);
		currentDelay = delay.getRandomValueInt();

		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(EntityAttackListener.class, this);
		eventManager.remove(TickListener.class, this);
		resetInput();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || !mc.player.isAlive() || mc.options == null || mc.gui.screen() != null) {
			resetInput();
			return;
		}
		if (!((IKeyBinding) mc.options.keyUp).isActuallyPressed()) {
			sprinting = false;
			holdingForward = false;
			Argon.INSTANCE.getActionCoordinator().releaseInput(this, InputKey.FORWARD);
			return;
		}

		if (!inAir.getValue() && !mc.player.onGround()) {
			resetInput();
			return;
		}


		if (((IKeyBinding) mc.options.keyJump).isActuallyPressed() && !inAir.getValue()) {
			if (holdingForward || sprinting) {
				resetInput();
				return;
			}
		}

		if (holdingForward) {
			sprintTimer.reset();
			sprinting = true;
			holdingForward = false;
		}

		if (sprinting && !sprintTimer.delay(currentDelay)) suppressForward();
		if (sprinting && sprintTimer.delay(currentDelay)) {
			resetInput();
			currentDelay = delay.getRandomValueInt();
		}
	}

	@Override
	public void onEntityAttack(EntityAttackEvent event) {
		if (mc.player == null || mc.options == null || mc.gui.screen() != null || !event.wasSprinting) return;

		if (((IKeyBinding) mc.options.keyJump).isActuallyPressed() && !inAir.getValue()) return;

		if (!inAir.getValue() && !mc.player.onGround())
			return;

		if (mc.options.keyUp.isDown()) {
			sprintTimer.reset();
			holdingForward = true;
		}
	}

	private void resetInput() {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null)
			Argon.INSTANCE.getActionCoordinator().releaseInput(this, InputKey.FORWARD);
		holdingForward = false;
		sprinting = false;

	}

	private void suppressForward() {
		Argon.INSTANCE.getActionCoordinator().requestInput(this, InputKey.FORWARD, false,
				true, ActionPriorities.AUTOMATIC_COMBAT, ActionLifetime.TIMED, 2,
				"AutoWTap release forward");
	}

	@Override
	public void resetWorldState() {
		resetInput();
	}
}
