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
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase.Entry;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase.Kind;
import java.awt.Color;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;

/** Classifies chunks from multiple observable client-side signals. */
public final class NewChunks extends Module implements ChunkDataListener, BlockUpdateListener,
		GameRenderListener, TickListener, WorldStateResettable {
	private final ModeSetting<DisplayMode> display = new ModeSetting<>("Display", DisplayMode.NEW_AND_OLD,
			DisplayMode.class);
	private final NumberSetting altitude = new NumberSetting("Altitude", -64, 320, 0, 1);
	private final NumberSetting renderDistance = new NumberSetting("Render Distance", 8, 64, 32, 1)
			.setDescription("Chunk radius used only for rendering");
	private final BooleanSetting saveDiscoveries = new BooleanSetting("Save Discoveries", false);
	private final NumberSetting maximumRecords = new NumberSetting("Maximum Records", 128, 16384, 4096, 128);
	private final ColorSetting newColor = new ColorSetting("New Color", new Color(255, 65, 75, 75));
	private final ColorSetting oldColor = new ColorSetting("Old Color", new Color(70, 130, 255, 65));
	private final ColorSetting unknownColor = new ColorSetting("Unknown Color", new Color(145, 145, 145, 35))
			.visibleWhen(() -> display.isMode(DisplayMode.ALL));

	private final LinkedHashMap<ChunkPos, Classification> classifications = new LinkedHashMap<>();

	public NewChunks() {
		super(EncryptedString.of("New Chunks"),
				EncryptedString.of("Classifies loaded chunks as likely new, old, or unknown"), -1,
				Category.BASE_HUNTING);
		addSettings(display, altitude, renderDistance, saveDiscoveries, maximumRecords,
				newColor, oldColor, unknownColor);
	}

	@Override
	public void onEnable() {
		eventManager.add(ChunkDataListener.class, this);
		eventManager.add(BlockUpdateListener.class, this);
		eventManager.add(GameRenderListener.class, this);
		eventManager.add(TickListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(ChunkDataListener.class, this);
		eventManager.remove(BlockUpdateListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		eventManager.remove(TickListener.class, this);
		classifications.clear();
		if (!saveDiscoveries.getValue()) WorldDiscoveryDatabase.get().clearTemporary(
				Kind.NEW_CHUNK, Kind.OLD_CHUNK, Kind.UNKNOWN_CHUNK);
		WorldDiscoveryDatabase.get().flushNow();
	}

	@Override
	public void onChunkData(ChunkDataEvent event) {
		LevelChunk chunk = event.chunk;
		ChunkPos pos = chunk.getPos();
		if (classifications.containsKey(pos)) return;

		for (LevelChunkSection section : chunk.getSections()) {
			boolean unusedPlains = hasUnusedEntry(section.getBiomes(), biome -> biome.is(Biomes.PLAINS));
			boolean unusedAir = hasUnusedEntry(section.getStates(), BlockState::isAir);
			if (unusedPlains || unusedAir) {
				classify(pos, Classification.NEW, unusedPlains ? "unused_biome_palette" : "unused_air_palette");
				return;
			}
		}

		BlockPos flowing = findFlowingFluid(chunk);
		if (flowing != null) classify(pos, Classification.OLD, "flowing_fluid_in_initial_data");
		else classify(pos, Classification.UNKNOWN, "no_decisive_evidence");
	}

	@Override
	public void onBlockUpdate(BlockUpdateEvent event) {
		if (!isFlowing(event.state.getFluidState())) return;
		ChunkPos pos = ChunkPos.containing(event.pos);
		Classification previous = classifications.get(pos);
		if (previous == Classification.NEW || previous == Classification.OLD) return;
		classify(pos, Classification.NEW, "fluid_began_flowing_after_load");
	}

	private void classify(ChunkPos chunk, Classification classification, String evidence) {
		Classification previous = classifications.put(chunk, classification);
		while (classifications.size() > maximumRecords.getValueInt()) {
			ChunkPos first = classifications.keySet().iterator().next();
			classifications.remove(first);
		}
		BlockPos storagePos = new BlockPos(chunk.getMinBlockX(), 0, chunk.getMinBlockZ());
		if (previous != null && previous != classification) {
			WorldDiscoveryDatabase.get().removeExact(EnumSet.of(kind(previous)), storagePos);
		}
		WorldDiscoveryDatabase.get().putExact(kind(classification), storagePos,
				saveDiscoveries.getValue(), Map.of("evidence:" + evidence, 1), maximumRecords.getValueInt());
	}

	private static <T> boolean hasUnusedEntry(PalettedContainerRO<T> container, Predicate<T> predicate) {
		Set<T> palette = new HashSet<>();
		container.forEachInPalette(palette::add);
		if (palette.stream().noneMatch(predicate)) return false;
		Set<T> used = new HashSet<>();
		container.count((entry, count) -> {
			if (count > 0) used.add(entry);
		});
		return used.stream().noneMatch(predicate);
	}

	private static BlockPos findFlowingFluid(LevelChunk chunk) {
		LevelChunkSection[] sections = chunk.getSections();
		int minimumY = chunk.getMinY();
		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			LevelChunkSection section = sections[sectionIndex];
			if (section.hasOnlyAir() || !section.hasFluid()
					|| !section.maybeHas(state -> isFlowing(state.getFluidState()))) continue;
			for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
				if (!isFlowing(section.getFluidState(x, y, z))) continue;
				return new BlockPos(chunk.getPos().getMinBlockX() + x,
						minimumY + sectionIndex * 16 + y, chunk.getPos().getMinBlockZ() + z);
			}
		}
		return null;
	}

	private static boolean isFlowing(FluidState state) {
		return !state.isEmpty() && !state.isSource();
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (mc.player == null) return;
		ChunkPos playerChunk = mc.player.chunkPosition();
		int maxDistance = renderDistance.getValueInt();
		for (Entry entry : WorldDiscoveryDatabase.get().currentEntries(
				Kind.NEW_CHUNK, Kind.OLD_CHUNK, Kind.UNKNOWN_CHUNK)) {
			if (!visible(entry.kind())) continue;
			ChunkPos chunk = ChunkPos.containing(entry.pos());
			if (Math.abs(chunk.x() - playerChunk.x()) > maxDistance
					|| Math.abs(chunk.z() - playerChunk.z()) > maxDistance) continue;
			Color color = switch (entry.kind()) {
				case NEW_CHUNK -> newColor.getColor();
				case OLD_CHUNK -> oldColor.getColor();
				default -> unknownColor.getColor();
			};
			double y = altitude.getValue();
			AABB slab = new AABB(chunk.getMinBlockX(), y, chunk.getMinBlockZ(),
					chunk.getMaxBlockX() + 1.0D, y + 0.08D, chunk.getMaxBlockZ() + 1.0D);
			RenderUtils.renderFilledBox(slab, color);
			RenderUtils.renderBoxOutline(slab, new Color(color.getRed(), color.getGreen(), color.getBlue(), 180), 1.0F);
		}
	}

	private boolean visible(Kind kind) {
		return switch (display.getMode()) {
			case NEW_ONLY -> kind == Kind.NEW_CHUNK;
			case OLD_ONLY -> kind == Kind.OLD_CHUNK;
			case NEW_AND_OLD -> kind != Kind.UNKNOWN_CHUNK;
			case ALL -> true;
		};
	}

	@Override
	public void onTick() {
		WorldDiscoveryDatabase.get().flushIfDue();
	}

	@Override
	public void resetWorldState() {
		classifications.clear();
		WorldDiscoveryDatabase.get().clearTemporary(Kind.NEW_CHUNK, Kind.OLD_CHUNK, Kind.UNKNOWN_CHUNK);
	}

	private static Kind kind(Classification classification) {
		return switch (classification) {
			case NEW -> Kind.NEW_CHUNK;
			case OLD -> Kind.OLD_CHUNK;
			case UNKNOWN -> Kind.UNKNOWN_CHUNK;
		};
	}

	private enum Classification { NEW, OLD, UNKNOWN }
	public enum DisplayMode { NEW_ONLY, OLD_ONLY, NEW_AND_OLD, ALL }
}
