package dev.lvstrng.argon.utils.combat;

import dev.lvstrng.argon.Argon;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Bounded linear prediction with optional client-world collision stopping. */
public final class PositionPrediction {
	private PositionPrediction() {}

	public static Vec3 predict(Entity entity, int ticks, boolean collisionAware) {
		if (entity == null || ticks <= 0) return entity == null ? Vec3.ZERO : entity.position();
		Vec3 movement = entity.getDeltaMovement();
		Vec3 offset = Vec3.ZERO;
		AABB box = entity.getBoundingBox();
		for (int tick = 0; tick < Math.min(ticks, 20); tick++) {
			Vec3 next = offset.add(movement);
			if (collisionAware && Argon.mc.level != null
					&& !Argon.mc.level.noCollision(entity, box.move(next))) break;
			offset = next;
			movement = new Vec3(movement.x * 0.91D, movement.y, movement.z * 0.91D);
		}
		return entity.position().add(offset);
	}

	public static AABB predictBox(Entity entity, int ticks, boolean collisionAware) {
		Vec3 predicted = predict(entity, ticks, collisionAware);
		return entity.getBoundingBox().move(predicted.subtract(entity.position()));
	}
}
