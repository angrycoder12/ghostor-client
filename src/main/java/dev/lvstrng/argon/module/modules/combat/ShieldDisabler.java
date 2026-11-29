package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

public final class ShieldDisabler extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting hitDelay = new NumberSetting(EncryptedString.of("Hit Delay"), 0, 20, 0, 1);
	private final NumberSetting switchDelay = new NumberSetting(EncryptedString.of("Switch Delay"), 0, 20, 0, 1);
	private final BooleanSetting switchBack = new BooleanSetting(EncryptedString.of("Switch Back"), true);
	private final BooleanSetting requireHoldAxe = new BooleanSetting(EncryptedString.of("Hold Axe"), false);

	private final BooleanSetting stun = new BooleanSetting("Stun", false)
			.setDescription("Allows one follow-up hit after the axe recovers while the same opponent is targeted");
	private Player followUp;
	private int followUpUntil;
	private int hitClock;
	private int readyTick = Integer.MAX_VALUE;

	public ShieldDisabler() {
		super(EncryptedString.of("Shield Disabler"),
				EncryptedString.of("Automatically disables your opponents shield"),
				-1,
				Category.COMBAT);

		addSettings(switchDelay, hitDelay, switchBack, stun, requireHoldAxe);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		clearTargetState(false);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		clearTargetState(true);
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) {
			clearTargetState(true);
			return;
		}

		if(requireHoldAxe.getValue() && !(mc.player.getMainHandItem().getItem() instanceof AxeItem)) {
			clearTargetState(true);
			return;
		}

		if (!(mc.hitResult instanceof EntityHitResult entityHit)
				|| !(entityHit.getEntity() instanceof Player player)
				|| !WorldUtils.isValidCombatAttackTarget(player)
				|| mc.player.isUsingItem()
				|| !canEngage(player)) {
			clearTargetState(true);
			return;
		}

		int axeSlot = InventoryUtils.getAxeSlot();
		if (axeSlot < 0) {
			clearTargetState(true);
			return;
		}


		var coordinator = Argon.INSTANCE.getActionCoordinator();
		coordinator.requestHotbar(this, axeSlot, ActionPriorities.IMMEDIATE_COMBAT,
				ActionLifetime.TIMED, 2, "ShieldDisabler axe", switchBack.getValue(),
				() -> readyTick = mc.player.tickCount + switchDelay.getValueInt());
		if (hitClock > 0) { hitClock--; return; }
		if (mc.player.tickCount < readyTick || mc.player.getInventory().getSelectedSlot() != axeSlot) return;
		coordinator.requestAttack(this, player, ActionPriorities.IMMEDIATE_COMBAT,
				"ShieldDisabler shield stun", false, true,
				() -> mc.player.tickCount >= readyTick && mc.player.getAttackStrengthScale(0) >= 0.9F
						&& mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == player
						&& WorldUtils.isAxe(mc.player.getMainHandItem()) && WorldUtils.isValidCombatAttackTarget(player) && canEngage(player),
				() -> {
					boolean secondary = pendingFollowUp(player);
					if (!WorldUtils.hitEntity(player, true)) return;
					followUp = stun.getValue() && !secondary ? player : null;
					followUpUntil = mc.player.tickCount + 40;
					hitClock = hitDelay.getValueInt();
					coordinator.release(this, ActionType.HOTBAR);
					readyTick = Integer.MAX_VALUE;
				});
	}

	private boolean pendingFollowUp(Player player) {
		return stun.getValue() && player == followUp && mc.player.tickCount <= followUpUntil;
	}

	private boolean canEngage(Player player) {
		return pendingFollowUp(player) || player.isBlocking() && player.isHolding(Items.SHIELD)
				&& !WorldUtils.isShieldFacingAway(player);
	}

	private void clearTargetState(boolean restoreSlot) {
		followUp = null;
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null) {
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.ATTACK);
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
		}
		hitClock = hitDelay.getValueInt();
		readyTick = Integer.MAX_VALUE;
	}

	@Override
	public void resetWorldState() {
		clearTargetState(true);
	}
}
