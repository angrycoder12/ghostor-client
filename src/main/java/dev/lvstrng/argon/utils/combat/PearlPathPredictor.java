package dev.lvstrng.argon.utils.combat;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared 26.2 ender-pearl trajectory simulation for render and combat consumers. */
public final class PearlPathPredictor {
	private PearlPathPredictor() {}

	public static Prediction predict(ThrownEnderpearl pearl, int maximumSteps) {
		if (pearl == null || !pearl.isAlive() || maximumSteps <= 0) return null;
		int boundedSteps = Math.min(maximumSteps, 400);
		ArrayList<Vec3> points = new ArrayList<>(boundedSteps + 1);
		Vec3 position = pearl.position();
		Vec3 motion = pearl.getDeltaMovement();
		points.add(position);
		HitResult impact = null;
		int simulated = 0;

		for (; simulated < boundedSteps && position.y > pearl.level().getMinY() - 16; simulated++) {
			motion = motion.add(0.0D, -0.03D, 0.0D);
			boolean inWater = pearl.level().getFluidState(BlockPos.containing(position)).is(FluidTags.WATER);
			motion = motion.scale(inWater ? 0.8D : 0.99D);
			Vec3 next = position.add(motion);
			HitResult block = pearl.level().clip(new ClipContext(position, next,
					ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl));
			if (block.getType() != HitResult.Type.MISS) next = block.getLocation();

			Vec3 end = next;
			EntityHitResult entity = ProjectileUtil.getEntityHitResult(pearl.level(), pearl, position, end,
					new AABB(position, end).inflate(0.3D), candidate -> canHit(pearl, candidate), 256.0F);
			if (entity != null && (block.getType() == HitResult.Type.MISS
					|| position.distanceToSqr(entity.getLocation()) < position.distanceToSqr(block.getLocation()))) {
				impact = entity;
				next = entity.getLocation();
			} else if (block.getType() != HitResult.Type.MISS) impact = block;

			points.add(next);
			position = next;
			if (impact != null) {
				simulated++;
				break;
			}
		}
		return new Prediction(List.copyOf(points), impact, simulated);
	}

	private static boolean canHit(ThrownEnderpearl pearl, Entity entity) {
		return entity != pearl && entity != pearl.getOwner() && entity.isAlive()
				&& !entity.isSpectator() && entity.canBeHitByProjectile();
	}

	public record Prediction(List<Vec3> points, HitResult impact, int ticksToImpact) {
		public Vec3 landingPosition() {
			return impact == null || impact.getType() == HitResult.Type.MISS ? null : impact.getLocation();
		}
	}
}
