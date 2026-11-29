package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.AttackListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.WorldUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;

/** Uses real 26.2 critical conditions by delaying a requested hit until a jump descends. */
public final class Criticals extends Module implements AttackListener, TickListener, WorldStateResettable {
	private final BooleanSetting weaponOnly = new BooleanSetting("Weapon Only", true);
	private final BooleanSetting swing = new BooleanSetting("Swing", true);
	private final NumberSetting timeout = new NumberSetting("Timeout", 4, 30, 16, 1);
	private Entity pendingTarget;
	private int pendingTicks;

	public Criticals() {
		super(EncryptedString.of("Criticals"),
				EncryptedString.of("Delays ground attacks into genuine jump criticals"), -1,
				Category.COMBAT);
		addSettings(weaponOnly, swing, timeout);
	}

	@Override
	public void onEnable() {
		eventManager.add(AttackListener.class, this, 100);
		eventManager.add(TickListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(AttackListener.class, this);
		eventManager.remove(TickListener.class, this);
		clearPending();
	}

	@Override
	public void onAttack(AttackEvent event) {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| AutoGap.pausesDirectCombat() || !(mc.hitResult instanceof EntityHitResult hit)) return;
		Entity entity = hit.getEntity();
		if (!WorldUtils.canAttack(entity) || !(entity instanceof net.minecraft.world.entity.LivingEntity)) return;
		if (entity instanceof Player player && !WorldUtils.isValidCombatAttackTarget(player)) return;
		if (weaponOnly.getValue() && !WorldUtils.isWeapon(mc.player.getMainHandItem())) return;
		if (WorldUtils.isCrit(mc.player, entity)) return;
		if (!mc.player.onGround() || mc.player.isInWater() || mc.player.onClimbable()
				|| mc.player.isPassenger()) return;
		event.cancel();
		pendingTarget = entity;
		pendingTicks = 0;
		mc.player.jumpFromGround();
	}

	@Override
	public void onTick() {
		if (pendingTarget == null) return;
		if (mc.player == null || mc.level == null || mc.gameMode == null
				|| mc.gui.screen() != null || mc.player.isDeadOrDying() || mc.player.isSpectator()
				|| !(mc.hitResult instanceof EntityHitResult hit) || hit.getEntity() != pendingTarget
				|| weaponOnly.getValue() && !WorldUtils.isWeapon(mc.player.getMainHandItem())
				|| AutoGap.pausesDirectCombat() || pendingTarget.level() != mc.level || pendingTarget.isRemoved() || !pendingTarget.isAlive()
				|| ++pendingTicks > timeout.getValueInt()) {
			clearPending();
			return;
		}
		if (pendingTarget instanceof Player player && !WorldUtils.isValidCombatAttackTarget(player)) {
			clearPending();
			return;
		}
		if (!WorldUtils.isCrit(mc.player, pendingTarget)) return;
		Entity requested = pendingTarget;
		dev.lvstrng.argon.Argon.INSTANCE.getActionCoordinator().requestAttack(this, requested,
				dev.lvstrng.argon.utils.action.ActionPriorities.USER_TRIGGERED, "Criticals delayed hit", false, false,
				() -> mc.gui.screen() == null && requested == pendingTarget && WorldUtils.isCrit(mc.player, requested)
						&& WorldUtils.getHitResult(mc.player.entityInteractionRange()) instanceof EntityHitResult hitNow
						&& hitNow.getEntity() == requested && (!weaponOnly.getValue() || WorldUtils.isWeapon(mc.player.getMainHandItem())),
				() -> { WorldUtils.hitEntity(requested, swing.getValue()); clearPending(); });
	}

	@Override
	public void resetWorldState() {
		clearPending();
	}

	private void clearPending() {
		pendingTarget = null;
		pendingTicks = 0;
	}
}
