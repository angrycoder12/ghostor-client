package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.AttackListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.EntityHitResult;

/** Selects the strongest Breach mace for non-smash mace attacks, then restores the prior slot. */
public final class BreachSwap extends Module implements AttackListener, TickListener, WorldStateResettable {
	private final NumberSetting chance = new NumberSetting("Chance", 0, 100, 100, 1);
	private int borrowedSlot = -1;
	private int previousSlot = -1;
	private int restoreTicks;

	public BreachSwap() {
		super(EncryptedString.of("Breach Swap"),
				EncryptedString.of("Switches to the strongest Breach mace for normal mace hits"), -1,
				Category.MACE);
		addSetting(chance);
	}

	@Override
	public void onEnable() {
		eventManager.add(AttackListener.class, this, 100);
		eventManager.add(TickListener.class, this);
		resetWorldState();
	}

	@Override
	public void onDisable() {
		eventManager.remove(AttackListener.class, this);
		eventManager.remove(TickListener.class, this);
		restore();
	}

	@Override
	public void onAttack(AttackEvent event) {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| !(mc.hitResult instanceof EntityHitResult hit) || !hit.getEntity().isAlive()
				|| (hit.getEntity() instanceof net.minecraft.world.entity.player.Player player
				&& !dev.lvstrng.argon.utils.WorldUtils.isValidCombatAttackTarget(player))
				|| mc.player.fallDistance > 1.5F
				|| !(mc.player.getMainHandItem().getItem() instanceof MaceItem)
				|| ThreadLocalRandom.current().nextDouble(100.0D) >= chance.getValue()) return;
		int best = findBestBreachMace();
		int selected = mc.player.getInventory().getSelectedSlot();
		if (best < 0 || best == selected) return;
		if (previousSlot < 0) previousSlot = selected;
		borrowedSlot = best;
		InventoryUtils.setInvSlot(best);
		restoreTicks = 1;
	}

	@Override
	public void onTick() {
		if (previousSlot < 0) return;
		if (restoreTicks > 0) {
			restoreTicks--;
			return;
		}
		restore();
	}

	private int findBestBreachMace() {
		Registry<Enchantment> registry = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		Holder<Enchantment> breach = registry.get(Enchantments.BREACH).orElse(null);
		if (breach == null) return -1;
		int bestSlot = -1;
		int bestLevel = 0;
		for (int slot = 0; slot < 9; slot++) {
			ItemStack stack = mc.player.getInventory().getItem(slot);
			if (!(stack.getItem() instanceof MaceItem)) continue;
			int level = EnchantmentHelper.getItemEnchantmentLevel(breach, stack);
			if (level > bestLevel) {
				bestLevel = level;
				bestSlot = slot;
			}
		}
		return bestSlot;
	}

	private void restore() {
		if (previousSlot >= 0 && previousSlot < 9 && mc.player != null && mc.gameMode != null && mc.player.getInventory().getSelectedSlot() == borrowedSlot) {
			InventoryUtils.setInvSlot(previousSlot);
		}
		previousSlot = -1;
		restoreTicks = 0;
	}

	@Override
	public void resetWorldState() {
		restore();
	}
}
