package dev.lvstrng.argon.utils.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Bounded 26.2 ender-pearl launch solver used by Pearl Follow. */
public final class PearlLaunchSolver {
	private PearlLaunchSolver() {}

	public static Solution solve(Player player, Vec3 target, double maximumError) {
		if (player == null || target == null || maximumError <= 0.0D) return null;
		Vec3 start = new Vec3(player.getX(), player.getEyeY() - 0.1D, player.getZ());
		double dx = target.x - start.x;
		double dz = target.z - start.z;
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
		ArrayList<Sample> coarse = new ArrayList<>(86);
		for (float pitch = -85.0F; pitch <= 85.0F; pitch += 2.0F) {
			Sample sample = simulate(player, start, target, yaw, pitch);
			coarse.add(sample);
		}

		ArrayList<Sample> minima = new ArrayList<>();
		for (int index = 0; index < coarse.size(); index++) {
			Sample sample = coarse.get(index);
			if (sample == null) continue;
			double previous = index > 0 && coarse.get(index - 1) != null
					? coarse.get(index - 1).error() : Double.POSITIVE_INFINITY;
			double next = index + 1 < coarse.size() && coarse.get(index + 1) != null
					? coarse.get(index + 1).error() : Double.POSITIVE_INFINITY;
			if (sample.error() <= previous && sample.error() <= next) minima.add(sample);
		}
		minima.sort(Comparator.comparingDouble(Sample::error));
		ArrayList<Sample> candidates = new ArrayList<>(coarse.size() + 72);
		for (Sample sample : coarse) if (sample != null) candidates.add(sample);
		ArrayList<Float> refinedPitches = new ArrayList<>(3);
		for (Sample minimum : minima) {
			boolean separated = refinedPitches.stream()
					.noneMatch(pitch -> Math.abs(pitch - minimum.pitch()) < 6.0F);
			if (!separated) continue;
			refinedPitches.add(minimum.pitch());
			for (float pitch = minimum.pitch() - 2.2F; pitch <= minimum.pitch() + 2.2F; pitch += 0.2F) {
				if (pitch < -85.0F || pitch > 85.0F) continue;
				Sample sample = simulate(player, start, target, yaw, pitch);
				if (sample != null) candidates.add(sample);
			}
			if (refinedPitches.size() >= 3) break;
		}

		Sample best = null;
		for (Sample sample : candidates) {
			if (sample.error() > maximumError || (best != null && !better(sample, best))) continue;
			best = sample;
		}
		return best == null ? null
				: new Solution(yaw, best.pitch(), best.landing(), best.error(), best.ticks());
	}

	private static boolean better(Sample candidate, Sample current) {
		int comparison = Integer.compare(candidate.ticks(), current.ticks());
		if (comparison != 0) return comparison < 0;
		comparison = Double.compare(candidate.apex(), current.apex());
		if (comparison != 0) return comparison < 0;
		comparison = Double.compare(candidate.error(), current.error());
		if (comparison != 0) return comparison < 0;
		return candidate.pitch() > current.pitch();
	}

	private static Sample simulate(Player player, Vec3 start, Vec3 target, float yaw, float pitch) {
		double yawRadians = Math.toRadians(yaw);
		double pitchRadians = Math.toRadians(pitch);
		Vec3 motion = new Vec3(-Math.sin(yawRadians) * Math.cos(pitchRadians),
				-Math.sin(pitchRadians), Math.cos(yawRadians) * Math.cos(pitchRadians))
				.normalize().scale(1.5D);
		Vec3 position = start;
		double apex = position.y;
		for (int tick = 1; tick <= 400 && position.y > player.level().getMinY() - 16; tick++) {
			motion = motion.add(0.0D, -0.03D, 0.0D);
			boolean water = player.level().getFluidState(BlockPos.containing(position)).is(FluidTags.WATER);
			motion = motion.scale(water ? 0.8D : 0.99D);
			Vec3 next = position.add(motion);
			HitResult hit = player.level().clip(new ClipContext(position, next,
					ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
			if (hit.getType() != HitResult.Type.MISS) {
				Vec3 landing = hit.getLocation();
				return new Sample(pitch, landing, landing.distanceTo(target), tick, apex);
			}
			position = next;
			apex = Math.max(apex, position.y);
		}
		return null;
	}

	private record Sample(float pitch, Vec3 landing, double error, int ticks, double apex) {}
	public record Solution(float yaw, float pitch, Vec3 landing, double error, int ticks) {}
}
