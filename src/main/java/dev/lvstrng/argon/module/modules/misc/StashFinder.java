package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.event.events.BlockUpdateListener;
import dev.lvstrng.argon.event.events.ChunkDataListener;
import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ColorSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase.Entry;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase.Kind;
import java.awt.Color;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.DropperBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

/** Incrementally records loaded chunks with concentrated storage blocks. */
public final class StashFinder extends Module implements ChunkDataListener, BlockUpdateListener,
		TickListener, GameRenderListener, WorldStateResettable {
	private final NumberSetting minimumContainers = new NumberSetting("Minimum Containers", 1, 128, 6, 1);
	private final NumberSetting chunkRadius = new NumberSetting("Chunk Radius", 1, 64, 24, 1)
			.setDescription("Only evaluates chunks within this radius of the player");
	private final BooleanSetting includeChests = new BooleanSetting("Chests", true);
	private final BooleanSetting includeBarrels = new BooleanSetting("Barrels", true);
	private final BooleanSetting includeShulkers = new BooleanSetting("Shulker Boxes", true);
	private final BooleanSetting includeEnderChests = new BooleanSetting("Ender Chests", false);
	private final BooleanSetting includeFurnaces = new BooleanSetting("Furnaces", false);
	private final BooleanSetting includeHoppers = new BooleanSetting("Hoppers", true);
	private final BooleanSetting includeDispensers = new BooleanSetting("Dispensers and Droppers", false);
	private final BooleanSetting mergeNearbyChunks = new BooleanSetting("Merge Nearby Chunks", true);
	private final NumberSetting mergeRadius = new NumberSetting("Merge Chunk Radius", 0, 8, 1, 1)
			.visibleWhen(mergeNearbyChunks::getValue);
	private final BooleanSetting saveDiscoveries = new BooleanSetting("Save Discoveries", true);
	private final BooleanSetting notify = new BooleanSetting("Notify", true);
	private final NumberSetting maximumRecords = new NumberSetting("Maximum Records", 16, 4096, 512, 16);
	private final BooleanSetting renderMarkers = new BooleanSetting("Render Markers", true);
	private final ColorSetting markerColor = new ColorSetting("Marker Color", new Color(255, 204, 45, 95))
			.visibleWhen(renderMarkers::getValue);

	private final ArrayDeque<ChunkPos> pending = new ArrayDeque<>();
	private final Set<ChunkPos> queued = new HashSet<>();
	private final Set<ChunkPos> notified = new HashSet<>();
	private final Map<ChunkPos, Map<String, Integer>> currentCounts = new HashMap<>();

	public StashFinder() {
		super(EncryptedString.of("Stash Finder"),
				EncryptedString.of("Records loaded chunks with concentrated storage blocks"), -1,
				Category.BASE_HUNTING);
		addSettings(minimumContainers, chunkRadius, includeChests, includeBarrels,
				includeShulkers, includeEnderChests, includeFurnaces, includeHoppers,
				includeDispensers, mergeNearbyChunks, mergeRadius, saveDiscoveries, notify,
				maximumRecords, renderMarkers, markerColor);
	}

	@Override
	public void onEnable() {
		eventManager.add(ChunkDataListener.class, this);
		eventManager.add(BlockUpdateListener.class, this);
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
		if (mc.level != null && mc.player != null) WorldUtils.getLoadedChunks()
				.forEach(chunk -> enqueue(chunk.getPos()));
	}

	@Override
	public void onDisable() {
		eventManager.remove(ChunkDataListener.class, this);
		eventManager.remove(BlockUpdateListener.class, this);
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		clearRuntime();
		if (!saveDiscoveries.getValue()) WorldDiscoveryDatabase.get().clearTemporary(Kind.STASH);
		WorldDiscoveryDatabase.get().flushNow();
	}

	@Override
	public void onChunkData(ChunkDataEvent event) {
		enqueue(event.chunk.getPos());
	}

	@Override
	public void onBlockUpdate(BlockUpdateEvent event) {
		enqueue(ChunkPos.containing(event.pos));
	}

	private void enqueue(ChunkPos pos) {
		if (queued.add(pos) && pending.size() < 2048) pending.addLast(pos);
	}

	@Override
	public void onTick() {
		if (mc.level == null || mc.player == null) {
			clearRuntime();
			return;
		}
		for (int scanned = 0; scanned < 2 && !pending.isEmpty(); scanned++) {
			ChunkPos pos = pending.removeFirst();
			queued.remove(pos);
			if (!mc.level.hasChunk(pos.x(), pos.z())) continue;
			ChunkPos player = mc.player.chunkPosition();
			if (Math.abs(pos.x() - player.x()) > chunkRadius.getValueInt()
					|| Math.abs(pos.z() - player.z()) > chunkRadius.getValueInt()) continue;
			scan(mc.level.getChunk(pos.x(), pos.z()));
		}
		WorldDiscoveryDatabase.get().flushIfDue();
	}

	private void scan(LevelChunk chunk) {
		Map<String, Integer> counts = new HashMap<>();
		for (BlockEntity entity : chunk.getBlockEntities().values()) {
			String type = type(entity);
			if (type != null) counts.merge(type, 1, Integer::sum);
		}
		int total = counts.values().stream().mapToInt(Integer::intValue).sum();
		ChunkPos chunkPos = chunk.getPos();
		BlockPos center = new BlockPos(chunkPos.getMiddleBlockX(), mc.level.getMinY(), chunkPos.getMiddleBlockZ());
		if (total < minimumContainers.getValueInt()) {
			currentCounts.remove(chunkPos);
			if (!mergeNearbyChunks.getValue()) WorldDiscoveryDatabase.get().removeExact(EnumSet.of(Kind.STASH), center);
			return;
		}

		counts.put("total", total);
		currentCounts.put(chunkPos, Map.copyOf(counts));
		Map<String, Integer> combined = mergeNearbyChunks.getValue() ? combinedCounts(chunkPos) : counts;
		int mergeBlocks = mergeNearbyChunks.getValue() ? mergeRadius.getValueInt() * 16 : 0;
		Entry entry = WorldDiscoveryDatabase.get().replaceNearby(Kind.STASH, center, mergeBlocks,
				saveDiscoveries.getValue(), combined, maximumRecords.getValueInt());
		if (notify.getValue() && notified.add(chunkPos) && entry != null) {
			mc.player.sendSystemMessage(Component.literal("[Ghostor] Possible stash: "
					+ combined.getOrDefault("total", total) + " containers near "
					+ center.getX() + ", " + center.getZ()));
		}
	}

	private Map<String, Integer> combinedCounts(ChunkPos origin) {
		Map<String, Integer> combined = new HashMap<>();
		int radius = mergeRadius.getValueInt();
		for (Map.Entry<ChunkPos, Map<String, Integer>> entry : currentCounts.entrySet()) {
			if (Math.abs(entry.getKey().x() - origin.x()) > radius
					|| Math.abs(entry.getKey().z() - origin.z()) > radius) continue;
			entry.getValue().forEach((key, value) -> combined.merge(key, value, Integer::sum));
		}
		return combined;
	}

	private String type(BlockEntity entity) {
		if (entity instanceof ShulkerBoxBlockEntity) return includeShulkers.getValue() ? "shulkers" : null;
		if (entity instanceof EnderChestBlockEntity) return includeEnderChests.getValue() ? "ender_chests" : null;
		if (entity instanceof BarrelBlockEntity) return includeBarrels.getValue() ? "barrels" : null;
		if (entity instanceof ChestBlockEntity) return includeChests.getValue() ? "chests" : null;
		if (entity instanceof HopperBlockEntity) return includeHoppers.getValue() ? "hoppers" : null;
		if (entity instanceof AbstractFurnaceBlockEntity) return includeFurnaces.getValue() ? "furnaces" : null;
		if (entity instanceof DispenserBlockEntity || entity instanceof DropperBlockEntity)
			return includeDispensers.getValue() ? "dispensers_droppers" : null;
		return null;
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (!renderMarkers.getValue() || mc.player == null) return;
		for (Entry entry : WorldDiscoveryDatabase.get().currentEntries(Kind.STASH)) {
			BlockPos pos = entry.pos();
			double y = mc.player.getY();
			AABB marker = new AABB(pos.getX() - 1.0D, y - 1.0D, pos.getZ() - 1.0D,
					pos.getX() + 1.0D, y + 2.0D, pos.getZ() + 1.0D);
			RenderUtils.renderFilledBox(marker, markerColor.getColor());
			RenderUtils.renderBoxOutline(marker, new Color(markerColor.getColor().getRed(),
					markerColor.getColor().getGreen(), markerColor.getColor().getBlue(), 255), 1.2F);
		}
	}

	@Override
	public void resetWorldState() {
		clearRuntime();
		WorldDiscoveryDatabase.get().clearTemporary(Kind.STASH);
	}

	private void clearRuntime() {
		pending.clear();
		queued.clear();
		notified.clear();
		currentCounts.clear();
	}
}
