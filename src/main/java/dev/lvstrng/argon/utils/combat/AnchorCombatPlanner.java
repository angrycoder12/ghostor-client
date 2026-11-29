package dev.lvstrng.argon.utils.combat;

import dev.lvstrng.argon.utils.DamageUtils;
import dev.lvstrng.argon.utils.PlacementUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Shared, bounded respawn-anchor candidate evaluation for combat modules. */
public final class AnchorCombatPlanner {
	private AnchorCombatPlanner() {}

	public static Plan findBest(Player target, Vec3 predictedTarget, AABB predictedTargetBox,
			BlockPos center, int horizontalRadius, int below, int above, Rules rules) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || target == null || center == null || rules == null) return null;
		int radius = Math.max(0, Math.min(horizontalRadius, 4));
		int minimumY = Math.max(-3, below);
		int maximumY = Math.min(4, above);
		Plan best = null;
		for (int y = minimumY; y <= maximumY; y++) {
			for (int x = -radius; x <= radius; x++) {
				for (int z = -radius; z <= radius; z++) {
					Plan plan = evaluate(target, predictedTarget, predictedTargetBox,
							center.offset(x, y, z), rules);
					if (plan != null && (best == null || plan.score() > best.score())) best = plan;
				}
			}
		}
		return best;
	}

	public static Plan evaluate(Player target, Vec3 predictedTarget, AABB predictedTargetBox,
			BlockPos pos, Rules rules) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || target == null || predictedTarget == null
				|| predictedTargetBox == null || pos == null || rules == null) return null;
		if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > rules.actionRange()) return null;

		BlockState state = mc.level.getBlockState(pos);
		boolean existing = state.is(Blocks.RESPAWN_ANCHOR);
		if (existing) {
			if (!rules.useExisting()) return null;
		} else if (!state.isAir() || PlacementUtils.findSupport(pos) == null
				|| !mc.level.getEntities((Entity) null, new AABB(pos), Entity::isAlive).isEmpty()) {
			return null;
		}

		Vec3 explosion = Vec3.atCenterOf(pos);
		float targetDamage = DamageUtils.anchorDamage(target, predictedTarget, predictedTargetBox,
				explosion, DamageUtils.HIT_FACTORY);
		float selfDamage = DamageUtils.anchorDamage(mc.player, mc.player.position(),
				mc.player.getBoundingBox(), explosion, DamageUtils.HIT_FACTORY);
		if (targetDamage < rules.minimumDamage() || selfDamage > rules.maximumSelfDamage()) return null;
		if (rules.antiSuicide()
				&& selfDamage >= mc.player.getHealth() + mc.player.getAbsorptionAmount()) return null;
		double score = targetDamage - selfDamage * rules.selfDamageWeight()
				+ (existing ? rules.existingAnchorBonus() : 0.0D);
		return new Plan(pos.immutable(), targetDamage, selfDamage, score, existing);
	}

	public record Rules(double actionRange, float minimumDamage, float maximumSelfDamage,
			boolean antiSuicide, boolean useExisting, double selfDamageWeight,
			double existingAnchorBonus) {
		public Rules {
			actionRange = Math.max(0.0D, actionRange);
			minimumDamage = Math.max(0.0F, minimumDamage);
			maximumSelfDamage = Math.max(0.0F, maximumSelfDamage);
			selfDamageWeight = Math.max(0.0D, selfDamageWeight);
		}
	}

	public record Plan(BlockPos pos, float targetDamage, float selfDamage, double score,
			boolean existingAnchor) {}
}
