package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.AttackListener;
import dev.lvstrng.argon.event.events.ItemUseListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.KeybindSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.imixin.IKeyBinding;
import dev.lvstrng.argon.utils.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;

public final class AutoHitCrystal extends Module implements TickListener, ItemUseListener, AttackListener, WorldStateResettable {
	private final KeybindSetting activateKey = new KeybindSetting(EncryptedString.of("Activate Key"), GLFW.GLFW_MOUSE_BUTTON_RIGHT, false)
			.setDescription(EncryptedString.of("Key that does hit crystalling"));
	private final BooleanSetting checkPlace = new BooleanSetting(EncryptedString.of("Check Place"), false)
			.setDescription(EncryptedString.of("Checks if you can place the obsidian on that block"));
	private final NumberSetting switchDelay = new NumberSetting(EncryptedString.of("Switch Delay"), 0, 20, 0, 1);
	private final NumberSetting switchChance = new NumberSetting(EncryptedString.of("Switch Chance"), 0, 100, 100, 1);
	private final NumberSetting placeDelay = new NumberSetting(EncryptedString.of("Place Delay"), 0, 20, 0, 1);
	private final NumberSetting placeChance = new NumberSetting(EncryptedString.of("Place Chance"), 0, 100, 100, 1).setDescription(EncryptedString.of("Randomization"));
	private final BooleanSetting workWithTotem = new BooleanSetting(EncryptedString.of("Work With Totem"), false);
	private final BooleanSetting workWithCrystal = new BooleanSetting(EncryptedString.of("Work With Crystal"), false);
	private final BooleanSetting swordSwap = new BooleanSetting(EncryptedString.of("Sword Swap"), true);

	private int placeClock = 0;
	private int switchClock = 0;
	private boolean active;
	private boolean crystalling;
	private boolean crystalSelected;
	private int borrowedSlot = -1;
	private int previousSlot = -1;

	public AutoHitCrystal() {
		super(EncryptedString.of("Auto Hit Crystal"),
				EncryptedString.of("Automatically hit-crystals for you"),
				-1,
				Category.COMBAT);
		addSettings(activateKey, checkPlace, switchDelay, switchChance, placeDelay, placeChance, workWithTotem, workWithCrystal, swordSwap);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		eventManager.add(ItemUseListener.class, this);
		eventManager.add(AttackListener.class, this);
		reset();

		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(ItemUseListener.class, this);
		eventManager.remove(AttackListener.class, this);
		reset();
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		reset();
	}

	@Override
	public void onTick() {
		int randomNum = MathUtils.randomInt(1, 100);

		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| activateKey.getKey() < 0 || AutoGap.pausesDirectCombat()) {
			reset();
			return;
		}

		if (KeyUtils.isKeyPressed(activateKey.getKey())) {
			if(mc.hitResult instanceof BlockHitResult hitResult && mc.hitResult.getType() == HitResult.Type.BLOCK)
				if(!active && !BlockUtils.canPlaceBlockClient(hitResult.getBlockPos()) && checkPlace.getValue())
					return;

			ItemStack mainHandStack = mc.player.getMainHandItem();

			if (!(WorldUtils.isSword(mainHandStack) || (workWithTotem.getValue() && mainHandStack.is(Items.TOTEM_OF_UNDYING)) || workWithCrystal.getValue() && mainHandStack.is(Items.END_CRYSTAL)) && !active)
				return;
			else if(mc.hitResult instanceof BlockHitResult hitResult && !active) {
				if(swordSwap.getValue()) {
					if (mc.hitResult.getType() == HitResult.Type.BLOCK) {
						Block block = mc.level.getBlockState(hitResult.getBlockPos()).getBlock();

						crystalling = block == Blocks.OBSIDIAN || block == Blocks.BEDROCK;
					}
				}
			}

			active = true;
			if (previousSlot == -1)
				previousSlot = mc.player.getInventory().getSelectedSlot();

			if (!crystalling) {
				if (mc.hitResult instanceof BlockHitResult hit) {
					if (hit.getType() == HitResult.Type.MISS)
						return;

					if (!BlockUtils.isBlock(hit.getBlockPos(), Blocks.OBSIDIAN)) {
						if(BlockUtils.isBlock(hit.getBlockPos(), Blocks.RESPAWN_ANCHOR) && BlockUtils.isAnchorCharged(hit.getBlockPos()))
							return;

						mc.options.keyUse.setDown(false);

						if (!mc.player.getMainHandItem().is(Items.OBSIDIAN)) {
							if (switchClock > 0) {
								switchClock--;
								return;
							}

							if (randomNum <= switchChance.getValueInt()) {
								switchClock = switchDelay.getValueInt();
								if (InventoryUtils.selectItemFromHotbar(Items.OBSIDIAN)) borrowedSlot = mc.player.getInventory().getSelectedSlot();
							}
						}

						if (mc.player.getMainHandItem().is(Items.OBSIDIAN)) {
							if (placeClock > 0) {
								placeClock--;
								return;
							}

							randomNum = MathUtils.randomInt(1, 100);

							if (randomNum <= placeChance.getValueInt()) {
								if (!WorldUtils.placeBlock(hit, true)) return;

								placeClock = placeDelay.getValueInt();
								crystalling = true;
							}
						}
					}
				}
			}

			if (crystalling) {
				if (!mc.player.getMainHandItem().is(Items.END_CRYSTAL) && !crystalSelected) {
					if (switchClock > 0) {
						switchClock--;
						return;
					}

					randomNum = MathUtils.randomInt(1, 100);

					if (randomNum <= switchChance.getValueInt()) {
						crystalSelected = InventoryUtils.selectItemFromHotbar(Items.END_CRYSTAL);
						if (crystalSelected) borrowedSlot = mc.player.getInventory().getSelectedSlot();
						switchClock = switchDelay.getValueInt();
					}
				}

				if (mc.player.getMainHandItem().is(Items.END_CRYSTAL)) {
					if (placeClock > 0) {
						placeClock--;
						return;
					}
					if (mc.hitResult instanceof BlockHitResult hit
							&& (BlockUtils.isBlock(hit.getBlockPos(), Blocks.OBSIDIAN)
							|| BlockUtils.isBlock(hit.getBlockPos(), Blocks.BEDROCK))
							&& CrystalUtils.canPlaceCrystalClientAssumeObsidian(hit.getBlockPos())
							&& randomNum <= placeChance.getValueInt()) {
						if (!WorldUtils.placeBlock(hit, true)) return;
						placeClock = placeDelay.getValueInt();
					}
				}
			}
		} else reset();
	}

	@Override
	public void onItemUse(ItemUseEvent event) {
		if (!active || mc.player == null || mc.gui.screen() != null) return;
		ItemStack mainHandStack = mc.player.getMainHandItem();
		if ((mainHandStack.is(Items.END_CRYSTAL) || mainHandStack.is(Items.OBSIDIAN)) && !((IKeyBinding) mc.options.keyUse).isActuallyPressed())
			event.cancel();
	}

	public void reset() {
		if (mc.player != null && previousSlot >= 0 && previousSlot < 9 && mc.player.getInventory().getSelectedSlot() == borrowedSlot)
			InventoryUtils.setInvSlot(previousSlot);
		if (active && mc.options != null)
			((IKeyBinding) mc.options.keyUse).resetPressed();
		placeClock = placeDelay.getValueInt();
		switchClock = switchDelay.getValueInt();
		active = false;
		crystalling = false;
		crystalSelected = false;
		borrowedSlot = -1;
		previousSlot = -1;
	}

	@Override
	public void onAttack(AttackEvent event) {
		if (!active || mc.player == null || mc.gui.screen() != null) return;
		if (mc.player.getMainHandItem().is(Items.END_CRYSTAL) && !((IKeyBinding) mc.options.keyAttack).isActuallyPressed())
			event.cancel();
	}
}
