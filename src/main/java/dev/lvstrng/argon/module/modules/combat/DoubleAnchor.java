package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.BlockUtils;
import dev.lvstrng.argon.utils.EncryptedString;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import dev.lvstrng.argon.imixin.IKeyBinding;
import net.minecraft.world.attribute.EnvironmentAttributes;

public final class DoubleAnchor extends Module implements TickListener, WorldStateResettable {
	public DoubleAnchor() {
		super(EncryptedString.of("Double Anchor"),
				EncryptedString.of("Helps you do the air place/double anchor"),
				-1,
				Category.COMBAT);
	}

	private BlockPos pos;
	private int count;

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		pos = null;
		count = 0;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		resetInteraction();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| mc.level.environmentAttributes().getDimensionValue(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS)) {
			resetInteraction();
			return;
		}
		if (!((IKeyBinding) mc.options.keyUse).isActuallyPressed()) {
			resetInteraction();
			return;
		}
		{
			if (mc.player.getMainHandItem().is(Items.RESPAWN_ANCHOR)) {
				if (mc.hitResult instanceof BlockHitResult h && BlockUtils.isAnchorCharged(h.getBlockPos())) {
						if (h.getBlockPos().equals(pos)) {
							if (count >= 1) return;
						} else {
							pos = h.getBlockPos();
							count = 0;
						}

						if (mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, h).consumesAction()) count++;
				} else resetInteraction();
			} else resetInteraction();
		}
	}

	private void resetInteraction() {
		pos = null;
		count = 0;
	}

	@Override
	public void resetWorldState() {
		resetInteraction();
	}
}
