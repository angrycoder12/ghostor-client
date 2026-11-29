package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.*;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class AutoDoubleHand extends Module implements TickListener, WorldStateResettable {
	private final BooleanSetting stopOnCrystal = new BooleanSetting(EncryptedString.of("Stop On Crystal"), false)
			.setDescription(EncryptedString.of("Stops while Auto Crystal is running"));
	private final BooleanSetting checkShield = new BooleanSetting(EncryptedString.of("Check Shield"), false)
			.setDescription(EncryptedString.of("Checks if you're blocking with a shield"));

	private final BooleanSetting onPop = new BooleanSetting(EncryptedString.of("On Pop"), false)
			.setDescription(EncryptedString.of("Switches to a totem if you pop"));
	private final BooleanSetting onHealth = new BooleanSetting(EncryptedString.of("On Health"), false)
			.setDescription(EncryptedString.of("Switches to totem if low on health"));
	private final BooleanSetting predict = new BooleanSetting(EncryptedString.of("Predict Damage"), true);

	private final NumberSetting health = new NumberSetting(EncryptedString.of("Health"), 1, 20, 2, 1)
			.setDescription(EncryptedString.of("Health to trigger at"));
	private final BooleanSetting onGround = new BooleanSetting(EncryptedString.of("On Ground"), true)
			.setDescription(EncryptedString.of("Whether crystal damage is checked on ground or not"));
	private final BooleanSetting checkPlayers = new BooleanSetting(EncryptedString.of("Check Players"), true)
			.setDescription(EncryptedString.of("Checks for nearby players"));

	private final NumberSetting distance = new NumberSetting(EncryptedString.of("Distance"), 1, 10, 5, 0.1)
			.setDescription(EncryptedString.of("Player distance"));
	private final BooleanSetting predictCrystals = new BooleanSetting(EncryptedString.of("Predict Crystals"), false);
	private final BooleanSetting checkAim = new BooleanSetting(EncryptedString.of("Check Aim"), false)
			.setDescription(EncryptedString.of("Checks if the opponent is aiming at obsidian"));
	private final BooleanSetting checkItems = new BooleanSetting(EncryptedString.of("Check Items"), false)
			.setDescription(EncryptedString.of("Checks if the opponent is holding crystals"));

	private final NumberSetting activatesAbove = new NumberSetting(EncryptedString.of("Activates Above"), 0, 4, 0.2, 0.1)
			.setDescription(EncryptedString.of("Height to trigger at"));

	private boolean belowHealth;
	private boolean popped;

	public AutoDoubleHand() {
		super(EncryptedString.of("Auto Double Hand"),
				EncryptedString.of("Automatically switches to your totem when you're about to pop"),
				-1,
				Category.COMBAT);
		addSettings(stopOnCrystal, checkShield, onPop, onHealth, predict, health, onGround, checkPlayers, distance, predictCrystals, checkAim, checkItems, activatesAbove);
		belowHealth = false;
		popped = false;
	}

	@Override
	public void onEnable() {
		resetRuntimeState();
		eventManager.add(TickListener.class, this);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		resetRuntimeState();
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		resetRuntimeState();
	}

	public void onDeathProtection() {
		if (isEnabled() && !isClientDisabled() && onPop.getValue()) popped = true;
	}

	private void resetRuntimeState() {
		belowHealth = false;
		popped = false;
	}

	@SuppressWarnings("all")
	@Override
	public void onTick() {
		boolean popThisTick = popped;
		popped = false;
		if (mc.player == null || mc.level == null || !mc.player.isAlive() || mc.gui.screen() != null) return;

		if(Argon.INSTANCE.getModuleManager().getModule(AutoCrystal.class).crystalling && stopOnCrystal.getValue())
			return;

		double squaredDistance = distance.getValue() * distance.getValue();

		if (checkShield.getValue() && mc.player.isBlocking())
			return;

		if (popThisTick && onPop.getValue()) equipTotem();

		if (mc.player.getHealth() <= health.getValue() && onHealth.getValue() && !belowHealth) {
			belowHealth = true;
			equipTotem();
		}

		if (mc.player.getHealth() > health.getValue())
			belowHealth = false;

		if(!predict.getValue())
			return;

		if (mc.player.getHealth() > 19)
			return;

		if (!onGround.getValue() && mc.player.onGround())
			return;

		if (checkPlayers.getValue() && mc.level.players().stream()
				.filter(WorldUtils::isValidCombatAimTarget)
				.noneMatch(p -> mc.player.distanceToSqr(p) <= squaredDistance))
			return;

		double above = activatesAbove.getValue();
		for (int i = 1; i <= (int) Math.ceil(above); i++) {
			if (!mc.level.getBlockState(BlockPos.containing(
					mc.player.getX(), mc.player.getY() - Math.min(above, i), mc.player.getZ())).isAir())
				return;
		}

		Vec3 playerPos = mc.player.position();
		BlockPos playerBlockPos = BlockPos.containing(playerPos.x, playerPos.y - above, playerPos.z);
		if (!mc.level.getBlockState(playerBlockPos).isAir())
			return;

		for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, mc.player.getBoundingBox().inflate(6))) {
			if (lethal(crystal.position())) {
				equipTotem();
				return;
			}
		}
		if (!predictCrystals.getValue()) return;
		BlockPos center = mc.player.blockPosition();
		BlockPos min = center.offset(-6, -8, -6);
		BlockPos max = center.offset(6, 2, 6);
		if (checkAim.getValue()) {
			// Raycast once per player. The former loop repeated this for every candidate base.
			for (var other : mc.level.players()) {
				if (!WorldUtils.isValidCombatAimTarget(other) || checkItems.getValue() && !other.isHolding(Items.END_CRYSTAL)) continue;
				Vec3 eyes = RotationUtils.getEyesPos(other);
				var hit = mc.level.clip(new ClipContext(eyes, eyes.add(RotationUtils.getPlayerLookVec(other).scale(4.5)),
						ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, other));
				BlockPos pos = hit.getBlockPos();
				if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && pos.getX() >= min.getX()
						&& pos.getX() <= max.getX() && pos.getY() >= min.getY() && pos.getY() <= max.getY()
						&& pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ() && dangerousBase(pos)) {
					equipTotem();
					return;
				}
			}
		} else {
			for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
				if (dangerousBase(pos)) { equipTotem(); return; }
			}
		}
	}

	private void equipTotem() {
		int selected = mc.player.getInventory().getSelectedSlot();
		if (mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) return;
		for (int slot = 0; slot < 9; slot++) {
			if (slot == selected || !mc.player.getInventory().getItem(slot).is(Items.TOTEM_OF_UNDYING)) continue;
			Argon.INSTANCE.getActionCoordinator().requestHotbar(this, slot,
					dev.lvstrng.argon.utils.action.ActionPriorities.LIFE_SAVING,
					dev.lvstrng.argon.utils.action.ActionLifetime.CURRENT_TICK, 1, "Emergency totem", false, null);
			return;
		}
	}

	private boolean lethal(Vec3 point) {
		return DamageUtils.crystalDamage(mc.player, point) >= mc.player.getHealth() + mc.player.getAbsorptionAmount();
	}

	private boolean dangerousBase(BlockPos base) {
		var state = mc.level.getBlockState(base);
		return (state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK))
				&& CrystalUtils.canPlaceCrystalClient(base) && lethal(Vec3.atBottomCenterOf(base.above()));
	}
}
