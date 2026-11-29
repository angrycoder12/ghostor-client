package dev.lvstrng.argon.module.modules.render;

import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.entity.TrappedChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

public final class StorageEsp extends Module implements GameRenderListener, TickListener, WorldStateResettable {
	private final NumberSetting alpha = new NumberSetting(EncryptedString.of("Alpha"), 1, 255, 125, 1);
	private final BooleanSetting tracers = new BooleanSetting(EncryptedString.of("Tracers"), false)
			.setDescription(EncryptedString.of("Draws a line from your player to the storage block"));
	private List<StorageEntry> storages = List.of();
	private ClientLevel cachedLevel;
	private int refreshTicks;

	public StorageEsp() {
		super(EncryptedString.of("Storage ESP"),
				EncryptedString.of("Renders storage blocks through walls"),
				-1,
				Category.RENDER);
		addSettings(alpha, tracers);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
		refreshTicks = 0;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.level == null || mc.player == null) {
			storages = List.of();
			cachedLevel = null;
			return;
		}
		if (cachedLevel != mc.level || refreshTicks-- <= 0) {
			cachedLevel = mc.level;
			refreshTicks = 20;
			rebuildStorageCache();
		}
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		renderStorages(event);
	}

	private Color getColor(BlockEntity blockEntity, int a) {
		if (blockEntity instanceof TrappedChestBlockEntity) {
			return new Color(200, 91, 0, a);
		} else if (blockEntity instanceof ChestBlockEntity) {
			return new Color(156, 91, 0, a);
		} else if (blockEntity instanceof EnderChestBlockEntity) {
			return new Color(117, 0, 255, a);
		} else if (blockEntity instanceof SpawnerBlockEntity) {
			return new Color(138, 126, 166, a);
		} else if (blockEntity instanceof ShulkerBoxBlockEntity) {
			return new Color(134, 0, 158, a);
		} else if (blockEntity instanceof FurnaceBlockEntity) {
			return new Color(125, 125, 125, a);
		} else if (blockEntity instanceof BarrelBlockEntity) {
			return new Color(255, 140, 140, a);
		} else if (blockEntity instanceof EnchantingTableBlockEntity) {
			return new Color(80, 80, 255, a);
		} else return new Color(255, 255, 255, 0);
	}

	private void renderStorages(GameRenderEvent event) {
		if (mc.level == null) {
			return;
		}

		Vec3 tracerStart = RenderUtils.getCameraPos();
		for (StorageEntry storage : storages) {
			Color color = new Color(storage.rgb, true);
			RenderUtils.renderFilledBox(new net.minecraft.world.phys.AABB(storage.pos).deflate(0.1D),
					new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha.getValueInt()));
			if (tracers.getValue()) {
				RenderUtils.renderLine(color, tracerStart, Vec3.atCenterOf(storage.pos));
			}
		}
	}

	private void rebuildStorageCache() {
		if (mc.level == null || mc.player == null) return;
		List<StorageEntry> refreshed = new ArrayList<>();
		WorldUtils.getLoadedChunks().forEach(chunk -> {
			for (BlockPos blockPos : chunk.getBlockEntitiesPos()) {
				BlockEntity blockEntity = mc.level.getBlockEntity(blockPos);
				if (blockEntity == null) continue;
				Color color = getColor(blockEntity, 255);
				if (color.getAlpha() != 0) refreshed.add(new StorageEntry(blockPos.immutable(), color.getRGB()));
			}
		});
		storages = List.copyOf(refreshed);
	}

	@Override
	public void resetWorldState() {
		storages = List.of();
		cachedLevel = null;
		refreshTicks = 0;
	}

	private record StorageEntry(BlockPos pos, int rgb) {}
}
