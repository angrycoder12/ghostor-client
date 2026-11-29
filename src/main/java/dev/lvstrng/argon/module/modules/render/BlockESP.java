package dev.lvstrng.argon.module.modules.render;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.config.ConfigManager;
import dev.lvstrng.argon.config.ConfigStateProvider;
import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.gui.ClickGui;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.modules.render.blockesp.BlockEspBlockData;
import dev.lvstrng.argon.module.modules.render.blockesp.BlockEspChunk;
import dev.lvstrng.argon.module.modules.render.blockesp.BlockEspEntry;
import dev.lvstrng.argon.module.modules.render.blockesp.BlockEspGroup;
import dev.lvstrng.argon.module.modules.render.blockesp.BlockEspShapeMode;
import dev.lvstrng.argon.module.setting.ActionSetting;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ColorSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.ClientState;
import dev.lvstrng.argon.utils.WorldUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoProperties;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/**
 * Chunk-cached Block ESP with native Ghostor settings and per-block overrides.
 * Loaded chunks are scanned on one background worker and never by the render loop.
 */
public final class BlockESP extends Module implements TickListener, GameRenderListener, PacketReceiveListener,
		ConfigStateProvider, WorldStateResettable {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int CACHE_OVERSCAN_MULTIPLIER = 4;
	private static final int MAX_CACHED_BLOCKS = 16_384;
	private static final int MAX_PENDING_BLOCK_UPDATES = 8_192;
	private static final int RECENTER_DISTANCE = 8;
	private static final int RECENTER_IDLE_TICKS = 10;
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir()
			.resolve("ghostor").resolve("block-esp.json");

	public final ActionSetting blocks = new ActionSetting("Blocks", this::openSelector)
			.setDescription("Choose blocks and edit individual overrides");
	public final ModeSetting<BlockEspShapeMode> shapeMode = new ModeSetting<>(
			"Shape Mode", BlockEspShapeMode.Both, BlockEspShapeMode.class);
	public final ColorSetting lineColor = new ColorSetting("Line Color", new Color(116, 92, 255, 255));
	public final ColorSetting sideColor = new ColorSetting("Side Color", new Color(116, 92, 255, 55));
	public final BooleanSetting tracers = new BooleanSetting("Tracers", false);
	public final ColorSetting tracerColor = new ColorSetting("Tracer Color", new Color(145, 125, 255, 210));
	public final NumberSetting renderDistance = new NumberSetting("Render Distance", 8, 256, 64, 4);
	public final NumberSetting maxBlocks = new NumberSetting("Max Blocks", 16, 4096, 512, 16);
	public final BooleanSetting throughWalls = new BooleanSetting("Through Walls", true);

	private final Set<String> selectedBlocks = new HashSet<>();
	private final Map<String, BlockEspBlockData> blockData = new HashMap<>();
	private final Long2ObjectOpenHashMap<BlockEspChunk> chunks = new Long2ObjectOpenHashMap<>();
	private final Map<Long, Integer> chunkUpdateVersions = new HashMap<>();
	private final Queue<ChunkOperation> pendingChunkOperations = new ConcurrentLinkedQueue<>();
	private final Queue<BlockPos> pendingBlockUpdates = new ConcurrentLinkedQueue<>();
	private int pendingBlockUpdateCount;
	private final LongOpenHashSet queuedChunks = new LongOpenHashSet();
	private final LongOpenHashSet coveredChunks = new LongOpenHashSet();
	private final Queue<ScanResult> scanResults = new ConcurrentLinkedQueue<>();
	private final Queue<FullScanResult> fullScanResults = new ConcurrentLinkedQueue<>();
	private final AtomicInteger scanGeneration = new AtomicInteger();
	private ExecutorService scanExecutor;
	private final BlockEspBlockData globalRenderData = new BlockEspBlockData();

	private List<BlockEspEntry> renderEntries = List.of();
	private List<BlockEspGroup> renderGroups = List.of();
	private ClientLevel cachedLevel;
	private boolean blacklist;
	private boolean rescanRequested;
	private boolean renderCacheDirty;
	private int entryCount;
	private int tickCounter;
	private int observedMaxBlocks = -1;
	private int observedRenderDistance = -1;
	private BlockPos lastSortPosition;
	private BlockPos lastCacheScanPosition;
	private BlockPos lastObservedPlayerPosition;
	private ChunkPos lastScanChunk;
	private boolean cacheWasTrimmed;
	private boolean rescanAfterCurrent;
	private volatile boolean blockUpdatesOverflowed;
	private int stationaryTicks;
	private Future<?> activeFullScan;

	public BlockESP() {
		super("Block ESP", "Highlights selected block types in the world", -1, Category.RENDER);
		addSettings(blocks, shapeMode, lineColor, sideColor, tracers, tracerColor,
				renderDistance, maxBlocks, throughWalls);
		loadConfig();
	}

	@Override
	public void onEnable() {
		ensureScanner();
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
		eventManager.add(PacketReceiveListener.class, this);
		rescanRequested = true;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		eventManager.remove(PacketReceiveListener.class, this);
		clearRuntimeCache();
		shutdownScanner();
		saveConfig();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.level == null || mc.player == null) {
			clearRuntimeCache();
			return;
		}
		if (cachedLevel != mc.level) {
			clearRuntimeCache();
			cachedLevel = mc.level;
			rescanRequested = true;
		}
		ChunkPos playerChunk = mc.player.chunkPosition();
		if (lastScanChunk == null || !lastScanChunk.equals(playerChunk)) {
			lastScanChunk = playerChunk;
		}
		BlockPos playerPos = mc.player.blockPosition();
		if (lastObservedPlayerPosition == null || !playerPos.equals(lastObservedPlayerPosition)) {
			lastObservedPlayerPosition = playerPos.immutable();
			stationaryTicks = 0;
		} else {
			stationaryTicks++;
		}
		if (cacheWasTrimmed && lastCacheScanPosition != null
				&& !playerPos.equals(lastCacheScanPosition)
				&& (movedAtLeast(playerPos, lastCacheScanPosition, RECENTER_DISTANCE)
				|| stationaryTicks >= RECENTER_IDLE_TICKS)) {
			// Recenter after meaningful travel or shortly after movement stops. The 4x
			// overflow keeps nearby ranking useful while walking; the debounce avoids
			// saturating the scanner with a full restart for every crossed block.
			requestCacheRefresh();
		}

		if (rescanRequested) {
			clearChunkData();
			startLoadedChunkScan();
			rescanRequested = false;
		}

		drainChunkOperations();
		drainFullScanResults();
		drainScanResults();
		drainBlockUpdates();
		if (activeFullScan != null && activeFullScan.isDone()) {
			activeFullScan = null;
			if (rescanAfterCurrent) {
				rescanAfterCurrent = false;
				requestRescan();
			}
		}

		int currentMax = maxBlocks.getValueInt();
		int currentDistance = renderDistance.getValueInt();
		if (currentMax != observedMaxBlocks || currentDistance != observedRenderDistance
				|| lastSortPosition == null || !lastSortPosition.equals(playerPos)) {
			if (observedMaxBlocks >= 0 && (currentMax != observedMaxBlocks
					|| currentDistance != observedRenderDistance)) {
				requestRescan();
			}
			observedMaxBlocks = currentMax;
			observedRenderDistance = currentDistance;
			lastSortPosition = playerPos.immutable();
			renderCacheDirty = true;
		}

		if (++tickCounter % 20 == 0) {
			reconcileLoadedChunks();
			pruneUnloadedChunks();
		}
		if (renderCacheDirty) rebuildRenderCache();
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (mc.level == null || mc.player == null) return;
		refreshGlobalRenderData();
		for (BlockEspEntry entry : renderEntries) entry.render(this);

		Vec3 start = mc.gameRenderer.mainCamera().position();
		for (BlockEspGroup group : renderGroups) {
			BlockEspBlockData data = resolveData(group.block());
			if (!data.tracer) continue;
			GizmoProperties line = Gizmos.line(start, group.center(), data.tracerColor);
			if (throughWalls()) line.setAlwaysOnTop();
		}
	}

	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (event.packet instanceof ClientboundLevelChunkWithLightPacket packet) {
			pendingChunkOperations.add(new ChunkOperation(false, packet.getX(), packet.getZ()));
		} else if (event.packet instanceof ClientboundForgetLevelChunkPacket packet) {
			pendingChunkOperations.add(new ChunkOperation(true, packet.pos().x(), packet.pos().z()));
		} else if (event.packet instanceof ClientboundBlockUpdatePacket packet) {
			queueBlockUpdate(packet.getPos());
		} else if (event.packet instanceof ClientboundSectionBlocksUpdatePacket packet) {
			packet.runUpdates((pos, state) -> queueBlockUpdate(pos));
		}
	}

	private void queueBlockUpdate(BlockPos pos) {
		synchronized (pendingBlockUpdates) {
			if (pendingBlockUpdateCount >= MAX_PENDING_BLOCK_UPDATES) {
				blockUpdatesOverflowed = true;
				return;
			}
			pendingBlockUpdates.add(pos.immutable());
			pendingBlockUpdateCount++;
		}
	}

	public ClientLevel minecraftLevel() {
		return mc.level;
	}

	public boolean throughWalls() {
		return throughWalls.getValue();
	}

	public boolean isBlacklist() {
		return blacklist;
	}

	public void setBlacklist(boolean blacklist) {
		if (this.blacklist == blacklist) return;
		this.blacklist = blacklist;
		requestRescan();
		ConfigManager.notifyChanged();
		saveConfig();
	}

	public boolean isListed(Block block) {
		return selectedBlocks.contains(id(block));
	}

	public boolean isRendered(Block block) {
		return matches(block);
	}

	public void toggleListed(Block block) {
		String id = id(block);
		if (!selectedBlocks.remove(id)) selectedBlocks.add(id);
		requestRescan();
		ConfigManager.notifyChanged();
	}

	public void clearSelected() {
		if (selectedBlocks.isEmpty()) return;
		selectedBlocks.clear();
		requestRescan();
		ConfigManager.notifyChanged();
	}

	public int selectedCount() {
		return selectedBlocks.size();
	}

	public boolean matches(Block block) {
		if (block == null || block.asItem() == Items.AIR) return false;
		boolean listed = selectedBlocks.contains(id(block));
		return blacklist ? !listed : listed;
	}

	public BlockEspBlockData customData(Block block) {
		refreshGlobalRenderData();
		String identifier = id(block);
		BlockEspBlockData existing = blockData.get(identifier);
		if (existing != null) return existing;
		BlockEspBlockData created = new BlockEspBlockData(
				globalRenderData.shapeMode, globalRenderData.lineColor(), globalRenderData.sideColor(),
				globalRenderData.tracer, globalRenderData.tracerColor());
		blockData.put(identifier, created);
		ConfigManager.notifyChanged();
		return created;
	}

	public BlockEspBlockData resolveData(Block block) {
		BlockEspBlockData custom = blockData.get(id(block));
		return custom != null && custom.useCustomSettings ? custom : globalRenderData;
	}

	public void markConfigChanged(boolean requiresRescan) {
		if (requiresRescan) requestRescan();
		renderCacheDirty = true;
		ConfigManager.notifyChanged();
	}

	@Override
	public JsonObject saveConfigState() {
		JsonObject state = new JsonObject();
		state.addProperty("blacklist", blacklist);
		state.add("selected", GSON.toJsonTree(selectedBlocks));
		state.add("blockSettings", GSON.toJsonTree(blockData));
		return state;
	}

	@Override
	public JsonObject defaultConfigState() {
		JsonObject state = new JsonObject();
		state.addProperty("blacklist", false);
		state.add("selected", new com.google.gson.JsonArray());
		state.add("blockSettings", new JsonObject());
		return state;
	}

	@Override
	public void validateConfigState(JsonObject state) {
		JsonElement blacklistValue = state.get("blacklist");
		if (blacklistValue != null && (!blacklistValue.isJsonPrimitive()
				|| !blacklistValue.getAsJsonPrimitive().isBoolean())) {
			throw new IllegalArgumentException("Invalid blacklist mode");
		}
		JsonElement selected = state.get("selected");
		if (selected != null && !selected.isJsonArray()) throw new IllegalArgumentException("Invalid selected blocks");
		if (selected != null) {
			for (JsonElement element : selected.getAsJsonArray()) {
				if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
					throw new IllegalArgumentException("Invalid block id");
				}
			}
		}
		JsonElement data = state.get("blockSettings");
		if (data != null && !data.isJsonObject()) throw new IllegalArgumentException("Invalid block settings");
		if (data != null) {
			for (Map.Entry<String, JsonElement> entry : data.getAsJsonObject().entrySet()) {
				if (Identifier.tryParse(entry.getKey()) == null || !entry.getValue().isJsonObject()) {
					throw new IllegalArgumentException("Invalid block settings entry");
				}
				BlockEspBlockData parsed = GSON.fromJson(entry.getValue(), BlockEspBlockData.class);
				if (parsed == null) throw new IllegalArgumentException("Invalid block override");
				parsed.validate();
			}
		}
	}

	@Override
	public void loadConfigState(JsonObject state) {
		validateConfigState(state);
		Set<String> loadedSelected = new HashSet<>();
		Map<String, BlockEspBlockData> loadedData = new HashMap<>();
		JsonElement selected = state.get("selected");
		if (selected != null) {
			for (JsonElement element : selected.getAsJsonArray()) {
				String value = element.getAsString();
				Identifier identifier = Identifier.tryParse(value);
				if (identifier != null && BuiltInRegistries.BLOCK.containsKey(identifier)) loadedSelected.add(value);
			}
		}
		JsonElement data = state.get("blockSettings");
		if (data != null) {
			for (Map.Entry<String, JsonElement> entry : data.getAsJsonObject().entrySet()) {
				Identifier identifier = Identifier.tryParse(entry.getKey());
				if (identifier == null || !BuiltInRegistries.BLOCK.containsKey(identifier)) continue;
				BlockEspBlockData parsed = GSON.fromJson(entry.getValue(), BlockEspBlockData.class);
				parsed.validate();
				loadedData.put(entry.getKey(), parsed);
			}
		}
		selectedBlocks.clear();
		selectedBlocks.addAll(loadedSelected);
		blockData.clear();
		blockData.putAll(loadedData);
		blacklist = getBoolean(state, "blacklist", false);
		requestRescan();
	}

	public String blockCategory(Block block) {
		String path = id(block);
		if (path.contains("ore") || path.contains("ancient_debris")) return "Ore";
		if (path.contains("chest") || path.contains("barrel") || path.contains("shulker")
				|| path.contains("hopper") || path.contains("furnace")) return "Container";
		if (path.contains("crafting") || path.contains("anvil") || path.contains("enchant")
				|| path.contains("beacon") || path.contains("spawner") || path.contains("table")) return "Utility";
		return "Other";
	}

	public void saveConfig() {
		// The old file remains a one-time migration source. Named configs now own
		// every Block ESP value so separate writes cannot bleed across profiles.
	}

	public static void onWorldChanged() {
		BlockESP module = getInstance();
		if (module != null) module.resetWorldState();
	}

	@Override
	public void resetWorldState() {
		clearRuntimeCache();
	}

	public static void onClientClosing() {
		BlockESP module = getInstance();
		if (module != null) {
			module.saveConfig();
			module.shutdownScanner();
		}
	}

	private static BlockESP getInstance() {
		if (Argon.INSTANCE == null || Argon.INSTANCE.getModuleManager() == null) return null;
		return Argon.INSTANCE.getModuleManager().getModule(BlockESP.class);
	}

	private void openSelector() {
		if (!ClientState.hasActiveWorld() || !(mc.gui.screen() instanceof ClickGui parent)) return;
		parent.openBlockSelector(this);
	}

	private void requestRescan() {
		rescanRequested = true;
		renderCacheDirty = true;
	}

	private void requestCacheRefresh() {
		if (rescanRequested) return;
		if (activeFullScan != null && !activeFullScan.isDone()) {
			rescanAfterCurrent = true;
			return;
		}
		requestRescan();
	}

	private void startLoadedChunkScan() {
		if (mc.player == null || mc.level == null) return;
		ensureScanner();
		lastCacheScanPosition = mc.player.blockPosition().immutable();
		cacheWasTrimmed = false;
		Vec3 scanCenter = mc.player.position();
		BlockPos scanBlockPos = mc.player.blockPosition().immutable();
		double distance = renderDistance.getValue();
		List<LevelChunk> loadedChunks = WorldUtils.getLoadedChunks()
				.filter(chunk -> chunkWithinDistance(chunk.getPos(), scanCenter, distance))
				.sorted(Comparator.comparingDouble(chunk ->
						chunkHorizontalDistanceSq(chunk.getPos(), scanCenter)))
				.toList();
		int generation = scanGeneration.get();
		Predicate<BlockState> filter = snapshotFilter();
		int resultLimit = perChunkResultLimit();
		activeFullScan = scanExecutor.submit(() -> {
			Comparator<BlockEspEntry> nearestFirst = Comparator.comparingDouble(
					entry -> entry.pos().distToCenterSqr(scanCenter));
			PriorityQueue<BlockEspEntry> nearest = new PriorityQueue<>(resultLimit, nearestFirst.reversed());
			for (LevelChunk chunk : loadedChunks) {
				if (Thread.currentThread().isInterrupted() || generation != scanGeneration.get()) return;
				if (nearest.size() >= resultLimit
						&& chunkHorizontalDistanceSq(chunk.getPos(), scanCenter)
						> nearest.peek().pos().distToCenterSqr(scanCenter)) break;
				BlockEspChunk scanned = BlockEspChunk.scan(chunk, filter, resultLimit, scanCenter);
				for (BlockEspEntry entry : scanned.entries().values()) {
					if (nearest.size() < resultLimit) nearest.add(entry);
					else if (nearestFirst.compare(entry, nearest.peek()) < 0) {
						nearest.poll();
						nearest.add(entry);
					}
				}
			}
			Long2ObjectOpenHashMap<BlockEspChunk> resultChunks = new Long2ObjectOpenHashMap<>();
			for (BlockEspEntry entry : nearest) {
				long key = ChunkPos.pack(entry.pos());
				BlockEspChunk resultChunk = resultChunks.computeIfAbsent(key,
						ignored -> new BlockEspChunk(new ChunkPos(
								entry.pos().getX() >> 4, entry.pos().getZ() >> 4)));
				resultChunk.put(entry.pos(), entry.state());
			}
			LongOpenHashSet covered = new LongOpenHashSet(loadedChunks.size());
			for (LevelChunk chunk : loadedChunks) covered.add(chunk.getPos().pack());
			fullScanResults.add(new FullScanResult(generation, resultChunks, covered,
					nearest.size(), scanBlockPos, nearest.size() >= resultLimit));
		});
	}

	private void scheduleChunkScan(long packedPos) {
		if (mc.level == null) return;
		int x = ChunkPos.getX(packedPos);
		int z = ChunkPos.getZ(packedPos);
		ChunkPos chunkPos = new ChunkPos(x, z);
		if (mc.player != null && !chunkWithinDistance(
				chunkPos, mc.player.position(), renderDistance.getValue())) return;
		if (!queuedChunks.add(packedPos)) return;
		ensureScanner();
		if (!mc.level.hasChunk(x, z)) {
			queuedChunks.remove(packedPos);
			return;
		}
		LevelChunk chunk = mc.level.getChunk(x, z);
		int generation = scanGeneration.get();
		Predicate<BlockState> filter = snapshotFilter();
		int resultLimit = perChunkResultLimit();
		Vec3 scanCenter = mc.player == null ? Vec3.ZERO : mc.player.position();
		int updateVersion = chunkUpdateVersions.getOrDefault(packedPos, 0);
		scanExecutor.execute(() -> {
			if (generation != scanGeneration.get()) return;
			BlockEspChunk scanned = BlockEspChunk.scan(chunk, filter, resultLimit, scanCenter);
			scanResults.add(new ScanResult(generation, packedPos, updateVersion, scanned));
		});
	}

	private void drainChunkOperations() {
		ChunkOperation operation;
		while ((operation = pendingChunkOperations.poll()) != null) {
			long key = ChunkPos.pack(operation.x, operation.z);
			if (operation.remove) removeChunk(key);
			else scheduleChunkScan(key);
		}
	}

	private void drainFullScanResults() {
		FullScanResult latest = null;
		FullScanResult result;
		while ((result = fullScanResults.poll()) != null) {
			if (result.generation == scanGeneration.get()) latest = result;
		}
		if (latest == null || mc.level == null) return;
		chunks.clear();
		chunks.putAll(latest.chunks);
		coveredChunks.clear();
		coveredChunks.addAll(latest.coveredChunks);
		entryCount = latest.entryCount;
		lastCacheScanPosition = latest.scanCenter;
		cacheWasTrimmed = latest.bounded;
		pruneUnloadedChunks();
		renderCacheDirty = true;
	}

	private void drainScanResults() {
		boolean changed = false;
		ScanResult result;
		while ((result = scanResults.poll()) != null) {
			if (result.generation != scanGeneration.get() || mc.level == null) continue;
			queuedChunks.remove(result.key);
			if (result.updateVersion != chunkUpdateVersions.getOrDefault(result.key, 0)) {
				// A block packet was applied while this background snapshot was being
				// built. Discard it rather than replacing the newer delta, then request
				// a fresh bounded scan of the still-loaded chunk.
				scheduleChunkScan(result.key);
				continue;
			}
			int x = ChunkPos.getX(result.key);
			int z = ChunkPos.getZ(result.key);
			if (!mc.level.hasChunk(x, z)) continue;
			BlockEspChunk old = chunks.put(result.key, result.chunk);
			coveredChunks.add(result.key);
			entryCount += result.chunk.size() - (old == null ? 0 : old.size());
			// A full per-chunk result means there may be additional matching blocks
			// behind the bounded result set. Treat it like a trimmed global cache so a
			// later removal or recenter can refill the missing candidates.
			if (result.chunk.size() >= perChunkResultLimit()) cacheWasTrimmed = true;
			changed = true;
		}
		if (changed) {
			trimGlobalCache(cacheEntryLimit());
			renderCacheDirty = true;
		}
	}

	private void drainBlockUpdates() {
		// A full scan is an atomic snapshot. Keep later packet deltas queued until
		// that snapshot is installed so the publication cannot overwrite a newer
		// removal/change and leave a ghost entry behind.
		if (activeFullScan != null && !activeFullScan.isDone()) return;
		int budget = 2048;
		while (budget-- > 0) {
			BlockPos pos;
			synchronized (pendingBlockUpdates) {
				pos = pendingBlockUpdates.poll();
				if (pos != null) pendingBlockUpdateCount--;
			}
			if (pos == null) break;
			updateBlock(pos);
		}
		if (entryCount > cacheEntryLimit()) trimGlobalCache(cacheEntryLimit());
		boolean refreshAfterOverflow = false;
		synchronized (pendingBlockUpdates) {
			if (blockUpdatesOverflowed && pendingBlockUpdates.isEmpty()) {
				blockUpdatesOverflowed = false;
				refreshAfterOverflow = true;
			}
		}
		if (refreshAfterOverflow) requestCacheRefresh();
	}

	/**
	 * Packet delivery and client-chunk insertion are not guaranteed to happen in
	 * the same order. Reconcile once per second so every chunk visible through
	 * the same loaded-chunk source as Storage ESP is eventually scanned.
	 */
	private void reconcileLoadedChunks() {
		if (mc.level == null || mc.player == null
				|| activeFullScan != null && !activeFullScan.isDone()) return;
		WorldUtils.getLoadedChunks().forEach(chunk -> {
			long key = chunk.getPos().pack();
			if (chunkWithinDistance(chunk.getPos(), mc.player.position(), renderDistance.getValue())
					&& !coveredChunks.contains(key) && !queuedChunks.contains(key)) scheduleChunkScan(key);
		});
	}

	private void updateBlock(BlockPos pos) {
		if (mc.level == null || !mc.level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return;
		long chunkKey = ChunkPos.pack(pos);
		chunkUpdateVersions.merge(chunkKey, 1, Integer::sum);
		BlockEspChunk chunk = chunks.get(chunkKey);
		BlockState state = mc.level.getBlockState(pos);
		boolean shouldTrack = !state.isAir() && matches(state.getBlock());
		if (chunk == null) {
			if (!shouldTrack) return;
			chunk = new BlockEspChunk(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4));
			chunks.put(chunkKey, chunk);
		}

		BlockEspEntry existing = chunk.get(pos);
		if (shouldTrack) {
			chunk.put(pos, state);
			if (existing == null) entryCount++;
		} else if (chunk.remove(pos)) {
			entryCount--;
			// Destructive trimming may have discarded the next valid candidate. A
			// bounded asynchronous rescan restores it without scanning in render code.
			if (cacheWasTrimmed) requestCacheRefresh();
		}
		renderCacheDirty = true;
	}

	private void pruneUnloadedChunks() {
		if (mc.level == null) return;
		List<Long> toRemove = new ArrayList<>();
		for (long key : coveredChunks) {
			if (!mc.level.hasChunk(ChunkPos.getX(key), ChunkPos.getZ(key))) toRemove.add(key);
		}
		toRemove.forEach(this::removeChunk);
	}

	private void removeChunk(long key) {
		chunkUpdateVersions.remove(key);
		BlockEspChunk removed = chunks.remove(key);
		if (removed != null) {
			entryCount -= removed.size();
			renderCacheDirty = true;
			if (cacheWasTrimmed) requestCacheRefresh();
		}
		coveredChunks.remove(key);
		queuedChunks.remove(key);
	}

	private void rebuildRenderCache() {
		if (mc.player == null) return;
		Vec3 player = mc.player.position();
		double maxDistanceSquared = renderDistance.getValue() * renderDistance.getValue();
		int limit = maxBlocks.getValueInt();
		Comparator<BlockEspEntry> nearestFirst = Comparator.comparingDouble(
				entry -> entry.pos().distToCenterSqr(player));
		PriorityQueue<BlockEspEntry> nearest = new PriorityQueue<>(limit, nearestFirst.reversed());
		for (BlockEspChunk chunk : chunks.values()) {
			for (BlockEspEntry entry : chunk.entries().values()) {
				double distance = entry.pos().distToCenterSqr(player);
				if (distance > maxDistanceSquared) continue;
				if (nearest.size() < limit) nearest.add(entry);
				else if (distance < nearest.peek().pos().distToCenterSqr(player)) {
					nearest.poll();
					nearest.add(entry);
				}
			}
		}
		List<BlockEspEntry> candidates = new ArrayList<>(nearest);
		candidates.sort(nearestFirst);
		renderEntries = List.copyOf(candidates);
		renderGroups = buildGroups(renderEntries);
		renderCacheDirty = false;
	}

	private List<BlockEspGroup> buildGroups(List<BlockEspEntry> entries) {
		Long2ObjectOpenHashMap<BlockEspEntry> byPosition = new Long2ObjectOpenHashMap<>(entries.size());
		for (BlockEspEntry entry : entries) byPosition.put(entry.pos().asLong(), entry);
		LongOpenHashSet visited = new LongOpenHashSet(entries.size());
		List<BlockEspGroup> groups = new ArrayList<>();
		Queue<BlockEspEntry> queue = new ArrayDeque<>();

		for (BlockEspEntry root : entries) {
			if (!visited.add(root.pos().asLong())) continue;
			BlockEspGroup group = new BlockEspGroup(root.block());
			queue.add(root);
			while (!queue.isEmpty()) {
				BlockEspEntry entry = queue.remove();
				group.add(entry);
				for (Direction direction : Direction.values()) {
					long neighborKey = BlockPos.offset(entry.pos().asLong(), direction);
					BlockEspEntry neighbor = byPosition.get(neighborKey);
					if (neighbor != null && neighbor.block() == root.block() && visited.add(neighborKey)) {
						queue.add(neighbor);
					}
				}
			}
			groups.add(group);
		}
		return List.copyOf(groups);
	}

	private Predicate<BlockState> snapshotFilter() {
		Set<String> selected = Set.copyOf(selectedBlocks);
		boolean blacklistSnapshot = blacklist;
		return state -> {
			if (state.isAir() || state.getBlock().asItem() == Items.AIR) return false;
			boolean listed = selected.contains(id(state.getBlock()));
			return blacklistSnapshot ? !listed : listed;
		};
	}

	private int perChunkResultLimit() {
		return cacheEntryLimit();
	}

	private int cacheEntryLimit() {
		long requested = (long) maxBlocks.getValueInt() * CACHE_OVERSCAN_MULTIPLIER;
		return (int) Math.min(MAX_CACHED_BLOCKS, requested);
	}

	private static boolean movedAtLeast(BlockPos current, BlockPos origin, int distance) {
		long dx = (long) current.getX() - origin.getX();
		long dy = (long) current.getY() - origin.getY();
		long dz = (long) current.getZ() - origin.getZ();
		long threshold = (long) distance * distance;
		return dx * dx + dy * dy + dz * dz >= threshold;
	}

	private void clearRuntimeCache() {
		clearChunkData();
		cachedLevel = null;
		rescanRequested = isEnabled();
	}

	private void clearChunkData() {
		scanGeneration.incrementAndGet();
		if (activeFullScan != null) {
			activeFullScan.cancel(true);
			activeFullScan = null;
		}
		chunks.clear();
		chunkUpdateVersions.clear();
		pendingChunkOperations.clear();
		synchronized (pendingBlockUpdates) {
			pendingBlockUpdates.clear();
			pendingBlockUpdateCount = 0;
			blockUpdatesOverflowed = false;
		}
		queuedChunks.clear();
		coveredChunks.clear();
		scanResults.clear();
		fullScanResults.clear();
		renderEntries = List.of();
		renderGroups = List.of();
		entryCount = 0;
		renderCacheDirty = true;
		lastSortPosition = null;
		lastCacheScanPosition = null;
		lastObservedPlayerPosition = null;
		lastScanChunk = null;
		cacheWasTrimmed = false;
		rescanAfterCurrent = false;
		stationaryTicks = 0;
	}

	private void trimGlobalCache(int limit) {
		if (mc.player == null || entryCount <= limit) return;
		cacheWasTrimmed = true;
		lastCacheScanPosition = mc.player.blockPosition().immutable();
		Vec3 center = mc.player.position();
		Comparator<BlockEspEntry> nearestFirst = Comparator.comparingDouble(
				entry -> entry.pos().distToCenterSqr(center));
		PriorityQueue<BlockEspEntry> nearest = new PriorityQueue<>(limit, nearestFirst.reversed());
		for (BlockEspChunk chunk : chunks.values()) {
			for (BlockEspEntry entry : chunk.entries().values()) {
				if (nearest.size() < limit) nearest.add(entry);
				else if (nearestFirst.compare(entry, nearest.peek()) < 0) {
					nearest.poll();
					nearest.add(entry);
				}
			}
		}
		LongOpenHashSet retained = new LongOpenHashSet(limit);
		for (BlockEspEntry entry : nearest) retained.add(entry.pos().asLong());
		entryCount = 0;
		for (BlockEspChunk chunk : chunks.values()) {
			chunk.retainPositions(retained);
			entryCount += chunk.size();
		}
	}

	private void ensureScanner() {
		if (scanExecutor != null && !scanExecutor.isShutdown()) return;
		scanExecutor = Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "Ghostor Block ESP Scanner");
			thread.setDaemon(true);
			return thread;
		});
	}

	private void shutdownScanner() {
		if (scanExecutor == null) return;
		scanExecutor.shutdownNow();
		scanExecutor = null;
	}

	private static boolean chunkWithinDistance(ChunkPos chunk, Vec3 center, double distance) {
		double closestX = Math.max(chunk.getMinBlockX(), Math.min(center.x, chunk.getMaxBlockX() + 1.0D));
		double closestZ = Math.max(chunk.getMinBlockZ(), Math.min(center.z, chunk.getMaxBlockZ() + 1.0D));
		double dx = center.x - closestX;
		double dz = center.z - closestZ;
		return dx * dx + dz * dz <= distance * distance;
	}

	private static double chunkHorizontalDistanceSq(ChunkPos chunk, Vec3 center) {
		double closestX = Math.max(chunk.getMinBlockX(), Math.min(center.x, chunk.getMaxBlockX() + 1.0D));
		double closestZ = Math.max(chunk.getMinBlockZ(), Math.min(center.z, chunk.getMaxBlockZ() + 1.0D));
		double dx = center.x - closestX;
		double dz = center.z - closestZ;
		return dx * dx + dz * dz;
	}

	private void refreshGlobalRenderData() {
		globalRenderData.shapeMode = shapeMode.getMode();
		globalRenderData.lineColor = lineColor.getArgb();
		globalRenderData.sideColor = sideColor.getArgb();
		globalRenderData.tracer = tracers.getValue();
		globalRenderData.tracerColor = tracerColor.getArgb();
	}

	private void loadConfig() {
		if (!Files.isRegularFile(CONFIG_PATH)) return;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(CONFIG_PATH)).getAsJsonObject();
			blacklist = getBoolean(root, "blacklist", false);
			JsonElement selected = root.get("selected");
			if (selected != null && selected.isJsonArray()) {
				selected.getAsJsonArray().forEach(element -> {
					String value = element.getAsString();
					Identifier id = Identifier.tryParse(value);
					if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) selectedBlocks.add(value);
				});
			}
			JsonElement data = root.get("blockSettings");
			if (data != null && data.isJsonObject()) {
				for (Map.Entry<String, JsonElement> entry : data.getAsJsonObject().entrySet()) {
					Identifier id = Identifier.tryParse(entry.getKey());
					if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) continue;
					BlockEspBlockData parsed = GSON.fromJson(entry.getValue(), BlockEspBlockData.class);
					if (parsed != null) {
						parsed.validate();
						blockData.put(entry.getKey(), parsed);
					}
				}
			}
			JsonElement globalElement = root.get("global");
			if (globalElement != null && globalElement.isJsonObject()) loadGlobal(globalElement.getAsJsonObject());
		} catch (Exception ignored) {
			selectedBlocks.clear();
			blockData.clear();
			blacklist = false;
		}
	}

	private void loadGlobal(JsonObject global) {
		try {
			if (global.has("shapeMode")) shapeMode.setMode(BlockEspShapeMode.valueOf(global.get("shapeMode").getAsString()));
		} catch (IllegalArgumentException ignored) {
		}
		if (global.has("lineColor")) lineColor.setArgb(global.get("lineColor").getAsInt());
		if (global.has("sideColor")) sideColor.setArgb(global.get("sideColor").getAsInt());
		if (global.has("tracers")) tracers.setValue(global.get("tracers").getAsBoolean());
		if (global.has("tracerColor")) tracerColor.setArgb(global.get("tracerColor").getAsInt());
		if (global.has("renderDistance")) renderDistance.setValue(global.get("renderDistance").getAsDouble());
		if (global.has("maxBlocks")) maxBlocks.setValue(global.get("maxBlocks").getAsDouble());
		if (global.has("throughWalls")) throughWalls.setValue(global.get("throughWalls").getAsBoolean());
	}

	private static boolean getBoolean(JsonObject object, String key, boolean fallback) {
		JsonElement element = object.get(key);
		return element != null && element.isJsonPrimitive() ? element.getAsBoolean() : fallback;
	}

	private static String id(Block block) {
		Identifier identifier = BuiltInRegistries.BLOCK.getKey(block);
		return identifier == null ? "minecraft:air" : identifier.toString();
	}

	private record ChunkOperation(boolean remove, int x, int z) {
	}

	private record ScanResult(int generation, long key, int updateVersion, BlockEspChunk chunk) {
	}

	private record FullScanResult(int generation, Long2ObjectOpenHashMap<BlockEspChunk> chunks,
			LongOpenHashSet coveredChunks, int entryCount, BlockPos scanCenter, boolean bounded) {
	}
}
