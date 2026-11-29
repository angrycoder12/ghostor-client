package dev.lvstrng.argon.module.modules.render.blockesp;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.Predicate;

/** Match cache for one loaded chunk. */
public final class BlockEspChunk {
	private final ChunkPos pos;
	private final Long2ObjectMap<BlockEspEntry> entries = new Long2ObjectOpenHashMap<>(64);

	public BlockEspChunk(ChunkPos pos) {
		this.pos = pos;
	}

	public ChunkPos pos() {
		return pos;
	}

	public Long2ObjectMap<BlockEspEntry> entries() {
		return entries;
	}

	public int size() {
		return entries.size();
	}

	public BlockEspEntry get(BlockPos pos) {
		return entries.get(pos.asLong());
	}

	public void put(BlockPos pos, BlockState state) {
		BlockEspEntry existing = entries.get(pos.asLong());
		if (existing == null) entries.put(pos.asLong(), new BlockEspEntry(pos, state));
		else existing.update(state);
	}

	public boolean remove(BlockPos pos) {
		return entries.remove(pos.asLong()) != null;
	}

	public void retainPositions(LongSet retained) {
		ObjectIterator<Long2ObjectMap.Entry<BlockEspEntry>> iterator = entries.long2ObjectEntrySet().iterator();
		while (iterator.hasNext()) {
			if (!retained.contains(iterator.next().getLongKey())) iterator.remove();
		}
	}

	public static BlockEspChunk scan(LevelChunk chunk, Predicate<BlockState> matcher,
			int resultLimit, Vec3 center) {
		BlockEspChunk result = new BlockEspChunk(chunk.getPos());
		if (resultLimit <= 0) return result;
		PriorityQueue<Candidate> nearest = new PriorityQueue<>(Math.min(resultLimit, 128),
				Comparator.comparingDouble(Candidate::distanceSq).reversed());
		LevelChunkSection[] sections = chunk.getSections();
		int minY = chunk.getMinY();
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();

		for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
			LevelChunkSection section = sections[sectionIndex];
			if (Thread.currentThread().isInterrupted()) return result;
			if (section == null || section.hasOnlyAir()) continue;
			section.acquire();
			try {
				if (!section.maybeHas(matcher)) continue;
				int baseY = minY + sectionIndex * 16;
				for (int y = 0; y < 16; y++) {
					for (int z = 0; z < 16; z++) {
						for (int x = 0; x < 16; x++) {
							BlockState state = section.getBlockState(x, y, z);
							if (!matcher.test(state)) continue;
							double dx = minX + x + 0.5D - center.x;
							double dy = baseY + y + 0.5D - center.y;
							double dz = minZ + z + 0.5D - center.z;
							double distanceSq = dx * dx + dy * dy + dz * dz;
							if (nearest.size() < resultLimit) {
								nearest.add(new Candidate(new BlockPos(minX + x, baseY + y, minZ + z), state, distanceSq));
							} else if (distanceSq < nearest.peek().distanceSq) {
								nearest.poll();
								nearest.add(new Candidate(new BlockPos(minX + x, baseY + y, minZ + z), state, distanceSq));
							}
						}
					}
				}
			} finally {
				section.release();
			}
		}
		for (Candidate candidate : nearest) result.put(candidate.pos, candidate.state);
		return result;
	}

	private record Candidate(BlockPos pos, BlockState state, double distanceSq) {}
}
