package dev.lvstrng.argon.utils.combat;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Bounded airborne landing estimate used by mace decisions. */
public final class MacePrediction {
	private MacePrediction() {}

	public static Landing predictLanding(Player player, int maximumTicks) {
		if (player == null || maximumTicks <= 0) return null;
		Vec3 position = player.position();
		Vec3 motion = player.getDeltaMovement();
		AABB box = player.getBoundingBox();
		double projectedFallDistance = Math.max(0.0D, player.fallDistance);

		for (int tick = 1; tick <= Math.min(maximumTicks, 80); tick++) {
			AABB moved = box.move(motion);
			if (!player.level().noCollision(player, moved)) {
				return new Landing(position, tick, projectedFallDistance);
			}
			position = position.add(motion);
			box = moved;
			if (motion.y < 0.0D) projectedFallDistance -= motion.y;
			double gravity = player.isNoGravity() ? 0.0D : player.getGravity();
			motion = new Vec3(motion.x * 0.91D, (motion.y - gravity) * 0.98D, motion.z * 0.91D);
		}
		return null;
	}

	public record Landing(Vec3 position, int ticks, double projectedFallDistance) {}
}
