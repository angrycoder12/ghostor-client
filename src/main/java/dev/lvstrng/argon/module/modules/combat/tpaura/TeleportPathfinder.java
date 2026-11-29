package dev.lvstrng.argon.module.modules.combat.tpaura;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A bounded, collision-aware A* search used only by TPAura. */
public final class TeleportPathfinder {
	private static final Vec3i[] CARDINAL_DIRECTIONS = {
			new Vec3i(-1, 0, 0), new Vec3i(1, 0, 0),
			new Vec3i(0, 0, -1), new Vec3i(0, 0, 1)
	};
	private static final Vec3i[] DIAGONAL_DIRECTIONS = {
			new Vec3i(-1, 0, -1), new Vec3i(1, 0, -1),
			new Vec3i(-1, 0, 1), new Vec3i(1, 0, 1)
	};

	private final ClientLevel level;
	private final Player player;

	public TeleportPathfinder(ClientLevel level, Player player) {
		this.level = level;
		this.player = player;
	}

	/**
	 * Finds a path whose final node is within {@code stopRange} of the requested end.
	 * The start node is intentionally omitted from the returned list.
	 */
	public List<BlockPos> find(BlockPos start, BlockPos end, int maxIterations, double maxCost,
			boolean allowDiagonal, boolean conservativeVertical, double stopRange) {
		if (start == null || end == null || start.closerThan(end, stopRange)) return List.of();

		PriorityQueue<OpenNode> open = new PriorityQueue<>(Comparator.comparingDouble(OpenNode::score));
		Map<BlockPos, Double> costs = new HashMap<>();
		Map<BlockPos, BlockPos> parents = new HashMap<>();
		costs.put(start, 0.0D);
		open.add(new OpenNode(start, heuristic(start, end), 0.0D));

		int iterations = 0;
		while (!open.isEmpty() && iterations++ < maxIterations) {
			OpenNode current = open.poll();
			double knownCost = costs.getOrDefault(current.position(), Double.POSITIVE_INFINITY);
			if (current.cost() > knownCost) continue;
			if (current.position().closerThan(end, stopRange)) {
				return reconstruct(start, current.position(), parents);
			}

			for (Neighbor neighbor : neighbors(current.position(), allowDiagonal, conservativeVertical)) {
				double nextCost = knownCost + neighbor.cost();
				if (nextCost > maxCost || nextCost >= costs.getOrDefault(neighbor.position(), Double.POSITIVE_INFINITY)) {
					continue;
				}
				costs.put(neighbor.position(), nextCost);
				parents.put(neighbor.position(), current.position());
				open.add(new OpenNode(neighbor.position(), nextCost + heuristic(neighbor.position(), end), nextCost));
			}
		}
		return List.of();
	}

	/** Turns block nodes into a packet path with a real maximum distance per packet. */
	public List<Vec3> packetPath(Vec3 start, List<BlockPos> nodes, double maximumStep, int maximumPackets) {
		if (nodes.isEmpty()) return List.of();
		double step = Math.max(0.25D, maximumStep);
		int packetLimit = Math.max(1, maximumPackets);
		List<Vec3> result = new ArrayList<>();
		Vec3 cursor = start;
		int index = 0;
		while (index < nodes.size()) {
			int furthest = index;
			for (int candidate = index; candidate < nodes.size(); candidate++) {
				Vec3 position = bottomCenter(nodes.get(candidate));
				if (cursor.distanceTo(position) > step || !segmentClear(cursor, position)) break;
				furthest = candidate;
			}

			Vec3 destination = bottomCenter(nodes.get(furthest));
			double distance = cursor.distanceTo(destination);
			if (distance > step) {
				int pieces = Math.max(1, (int) Math.ceil(distance / step));
				Vec3 origin = cursor;
				for (int piece = 1; piece <= pieces; piece++) {
					Vec3 position = origin.lerp(destination, piece / (double) pieces);
					if (!segmentClear(cursor, position)) return List.of();
					result.add(position);
					if (result.size() > packetLimit) return List.of();
					cursor = position;
				}
			} else {
				result.add(destination);
				if (result.size() > packetLimit) return List.of();
				cursor = destination;
			}
			index = furthest + 1;
		}
		return List.copyOf(result);
	}

	public boolean segmentClear(Vec3 from, Vec3 to) {
		double halfWidth = 0.3D;
		AABB swept = new AABB(
				Math.min(from.x, to.x) - halfWidth, Math.min(from.y, to.y), Math.min(from.z, to.z) - halfWidth,
				Math.max(from.x, to.x) + halfWidth, Math.max(from.y, to.y) + 1.8D,
				Math.max(from.z, to.z) + halfWidth);
		return !level.getBlockCollisions(player, swept).iterator().hasNext();
	}

	private List<Neighbor> neighbors(BlockPos position, boolean diagonals, boolean conservativeVertical) {
		List<Neighbor> result = new ArrayList<>(conservativeVertical ? 10 : 26);
		for (Vec3i direction : CARDINAL_DIRECTIONS) {
			addNeighbor(result, position, direction, false, conservativeVertical);
		}

		int verticalLimit = conservativeVertical ? 1 : 9;
		for (int offset = -verticalLimit; offset <= verticalLimit; offset++) {
			if (offset != 0) {
				addNeighbor(result, position, new Vec3i(0, offset, 0), false, conservativeVertical);
			}
		}

		if (diagonals) {
			for (Vec3i direction : DIAGONAL_DIRECTIONS) {
				addNeighbor(result, position, direction, true, conservativeVertical);
			}
		}
		return result;
	}

	private void addNeighbor(List<Neighbor> result, BlockPos origin, Vec3i direction, boolean diagonal,
			boolean requireSupport) {
		BlockPos candidate = origin.offset(direction).immutable();
		if (!passable(candidate) || !segmentClear(bottomCenter(origin), bottomCenter(candidate))) return;
		if (requireSupport && !isSupported(bottomCenter(candidate))) return;
		if (diagonal && (!passable(origin.offset(direction.getX(), 0, 0))
				|| !passable(origin.offset(0, 0, direction.getZ())))) return;
		result.add(new Neighbor(candidate, origin.distSqr(candidate)));
	}

	/** True when a player-sized box at this packet position has collision immediately below it. */
	public boolean isSupported(Vec3 position) {
		AABB standingBox = new AABB(position.x - 0.3D, position.y, position.z - 0.3D,
				position.x + 0.3D, position.y + 1.8D, position.z + 0.3D);
		return !level.noCollision(player, standingBox.move(0.0D, -0.05D, 0.0D));
	}

	private boolean passable(BlockPos position) {
		if (!level.isInsideBuildHeight(position) || !level.isInsideBuildHeight(position.above())
				|| !level.hasChunk(SectionPos.blockToSectionCoord(position.getX()),
						SectionPos.blockToSectionCoord(position.getZ()))
				|| !level.getWorldBorder().isWithinBounds(position)) return false;
		AABB box = new AABB(position.getX(), position.getY(), position.getZ(),
				position.getX() + 1.0D, position.getY() + 2.0D, position.getZ() + 1.0D);
		return !level.getBlockCollisions(player, box).iterator().hasNext();
	}

	private static List<BlockPos> reconstruct(BlockPos start, BlockPos end, Map<BlockPos, BlockPos> parents) {
		List<BlockPos> reversed = new ArrayList<>();
		BlockPos cursor = end;
		while (cursor != null && !cursor.equals(start)) {
			reversed.add(cursor);
			cursor = parents.get(cursor);
		}
		if (cursor == null) return List.of();
		java.util.Collections.reverse(reversed);
		return List.copyOf(reversed);
	}

	private static Vec3 bottomCenter(BlockPos position) {
		return new Vec3(position.getX() + 0.5D, position.getY(), position.getZ() + 0.5D);
	}

	private static double heuristic(BlockPos position, BlockPos end) {
		// Keep the same squared-distance weighting as the reference A* builder.
		return position.distSqr(end);
	}

	private record OpenNode(BlockPos position, double score, double cost) {}
	private record Neighbor(BlockPos position, double cost) {}
}
