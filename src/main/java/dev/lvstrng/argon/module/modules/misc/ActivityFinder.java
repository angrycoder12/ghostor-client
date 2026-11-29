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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/** Conservative density-based activity detector; it never labels a base as certain. */
public final class ActivityFinder extends Module implements ChunkDataListener, BlockUpdateListener,
		TickListener, GameRenderListener, WorldStateResettable {
	private final BooleanSetting portals = new BooleanSetting("Portals", true);
	private final BooleanSetting suspiciousActivity = new BooleanSetting("Suspicious Activity", true);
	private final NumberSetting minimumScore = new NumberSetting("Minimum Activity Score", 4, 100, 14, 1)
			.visibleWhen(suspiciousActivity::getValue);
	private final NumberSetting chunkRadius = new NumberSetting("Chunk Radius", 1, 64, 20, 1);
	private final BooleanSetting notify = new BooleanSetting("Notify", true);
	private final BooleanSetting saveDiscoveries = new BooleanSetting("Save Discoveries", true);
	private final NumberSetting maximumRecords = new NumberSetting("Maximum Records", 16, 4096, 512, 16);
	private final BooleanSetting renderMarkers = new BooleanSetting("Render Markers", true);
	private final ColorSetting portalColor = new ColorSetting("Portal Color", new Color(163, 76, 255, 105))
			.visibleWhen(renderMarkers::getValue);
	private final ColorSetting activityColor = new ColorSetting("Activity Color", new Color(255, 132, 48, 85))
			.visibleWhen(renderMarkers::getValue);

	private final ArrayDeque<ChunkPos> pending = new ArrayDeque<>();
	private final Set<ChunkPos> queued = new HashSet<>();
	private final Set<String> notified = new HashSet<>();

	public ActivityFinder() {
		super(EncryptedString.of("Activity Finder"),
				EncryptedString.of("Marks portals and conservative signs of constructed activity"), -1,
				Category.BASE_HUNTING);
		addSettings(portals, suspiciousActivity, minimumScore, chunkRadius, notify,
				saveDiscoveries, maximumRecords, renderMarkers, portalColor, activityColor);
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
		if (!saveDiscoveries.getValue()) WorldDiscoveryDatabase.get().clearTemporary(
				Kind.PORTAL, Kind.SUSPICIOUS_ACTIVITY);
		WorldDiscoveryDatabase.get().flushNow();
	}

	@Override
	public void onChunkData(ChunkDataEvent event) {
		enqueue(event.chunk.getPos());
	}

	@Override
	public void onBlockUpdate(BlockUpdateEvent event) {
		if (isCandidate(event.state)) enqueue(ChunkPos.containing(event.pos));
	}

	private void enqueue(ChunkPos pos) {
		if (pending.size() < 1024 && queued.add(pos)) pending.addLast(pos);
	}

	@Override
	public void onTick() {
		if (mc.level == null || mc.player == null) {
			clearRuntime();
			return;
		}
		if (!pending.isEmpty()) {
			ChunkPos pos = pending.removeFirst();
			queued.remove(pos);
			ChunkPos player = mc.player.chunkPosition();
			if (Math.abs(pos.x() - player.x()) <= chunkRadius.getValueInt()
					&& Math.abs(pos.z() - player.z()) <= chunkRadius.getValueInt()
					&& mc.level.hasChunk(pos.x(), pos.z())) scan(mc.level.getChunk(pos.x(), pos.z()));
		}
		WorldDiscoveryDatabase.get().flushIfDue();
	}

	private void scan(LevelChunk chunk) {
		Map<String, Integer> values = new HashMap<>();
		BlockPos firstPortal = null;
		BlockPos firstActivity = null;
		LevelChunkSection[] sections = chunk.getSections();
		int minimumY = chunk.getMinY();
		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			LevelChunkSection section = sections[sectionIndex];
			if (section.hasOnlyAir() || !section.maybeHas(ActivityFinder::isCandidate)) continue;
			for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
				BlockState state = section.getBlockState(x, y, z);
				String category = category(state);
				if (category == null) continue;
				BlockPos worldPos = new BlockPos(chunk.getPos().getMinBlockX() + x,
						minimumY + sectionIndex * 16 + y, chunk.getPos().getMinBlockZ() + z);
				if (category.equals("portals")) {
					if (firstPortal == null) firstPortal = worldPos;
				} else if (firstActivity == null) firstActivity = worldPos;
				values.merge(category, 1, Integer::sum);
			}
		}

		for (BlockEntity entity : chunk.getBlockEntities().values()) {
			if (entity instanceof ChestBlockEntity || entity instanceof BarrelBlockEntity
					|| entity instanceof ShulkerBoxBlockEntity || entity instanceof HopperBlockEntity) {
				values.merge("storage", 1, Integer::sum);
				if (firstActivity == null) firstActivity = entity.getBlockPos();
			}
		}

		if (portals.getValue() && firstPortal != null) {
			Entry entry = WorldDiscoveryDatabase.get().upsertNearby(Kind.PORTAL, firstPortal, 12,
					saveDiscoveries.getValue(), Map.of("portal_blocks", values.getOrDefault("portals", 1)),
					maximumRecords.getValueInt());
			notifyOnce("portal:" + chunk.getPos(), "Portal activity", entry);
		}

		int score = score(values);
		int categoryCount = activityCategoryCount(values);
		if (suspiciousActivity.getValue() && firstActivity != null
				&& score >= minimumScore.getValueInt() && categoryCount >= 2) {
			values.put("score", score);
			Entry entry = WorldDiscoveryDatabase.get().replaceNearby(Kind.SUSPICIOUS_ACTIVITY,
					firstActivity, 24, saveDiscoveries.getValue(), values, maximumRecords.getValueInt());
			notifyOnce("activity:" + chunk.getPos(), "Suspicious constructed activity", entry);
		}
	}

	private void notifyOnce(String key, String label, Entry entry) {
		if (!notify.getValue() || entry == null || !notified.add(key) || mc.player == null) return;
		mc.player.sendSystemMessage(Component.literal("[Ghostor] " + label + " near "
				+ entry.pos().getX() + ", " + entry.pos().getY() + ", " + entry.pos().getZ()));
	}

	private static int score(Map<String, Integer> values) {
		return Math.min(values.getOrDefault("storage", 0), 10) * 2
				+ Math.min(values.getOrDefault("utility", 0), 10) * 2
				+ Math.min(values.getOrDefault("beds", 0), 5) * 3
				+ Math.min(values.getOrDefault("access", 0), 12)
				+ Math.min(values.getOrDefault("rare_building", 0), 10) * 2;
	}

	private static int activityCategoryCount(Map<String, Integer> values) {
		int count = 0;
		for (String key : new String[] {"storage", "utility", "beds", "access", "rare_building"})
			if (values.getOrDefault(key, 0) > 0) count++;
		return count;
	}

	private static boolean isCandidate(BlockState state) {
		return category(state) != null;
	}

	private static String category(BlockState state) {
		if (state.is(BlockTags.PORTALS) || state.is(Blocks.END_PORTAL)
				|| state.is(Blocks.END_PORTAL_FRAME) || state.is(Blocks.NETHER_PORTAL)) return "portals";
		if (state.is(BlockTags.BEDS)) return "beds";
		if (state.is(BlockTags.DOORS) || state.is(BlockTags.TRAPDOORS)
				|| state.is(Blocks.LADDER)) return "access";
		if (state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.FURNACE)
				|| state.is(Blocks.BLAST_FURNACE) || state.is(Blocks.SMOKER)
				|| state.is(Blocks.BREWING_STAND) || state.is(Blocks.ENCHANTING_TABLE)
				|| state.is(BlockTags.ANVIL) || state.is(Blocks.CRAFTER)) return "utility";
		if (state.is(Blocks.RESPAWN_ANCHOR) || state.is(Blocks.BEACON)
				|| state.is(Blocks.ENDER_CHEST) || state.is(Blocks.LODESTONE)) return "rare_building";
		return null;
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (!renderMarkers.getValue()) return;
		for (Entry entry : WorldDiscoveryDatabase.get().currentEntries(
				Kind.PORTAL, Kind.SUSPICIOUS_ACTIVITY)) {
			Color color = entry.kind() == Kind.PORTAL ? portalColor.getColor() : activityColor.getColor();
			AABB marker = new AABB(entry.pos()).inflate(entry.kind() == Kind.PORTAL ? 0.75D : 1.5D);
			RenderUtils.renderFilledBox(marker, color);
			RenderUtils.renderBoxOutline(marker, new Color(color.getRed(), color.getGreen(), color.getBlue(), 230), 1.2F);
		}
	}

	@Override
	public void resetWorldState() {
		clearRuntime();
		WorldDiscoveryDatabase.get().clearTemporary(Kind.PORTAL, Kind.SUSPICIOUS_ACTIVITY);
	}

	private void clearRuntime() {
		pending.clear();
		queued.clear();
		notified.clear();
	}
}
