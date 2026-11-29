package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.utils.RenderUtils;
import java.awt.Color;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.WorldUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

public final class Hitboxes extends Module implements GameRenderListener {
	private static final Color OUTLINE = new Color(151, 112, 255, 210);
	private final NumberSetting playerExpansion = new NumberSetting("Player Expansion", 0, 2.0, 0.25, 0.05);
	private final BooleanSetting livingEntities = new BooleanSetting("Living Entities", false);
	private final NumberSetting entityExpansion = new NumberSetting("Entity Expansion", 0, 2.0, 0.15, 0.05)
			.visibleWhen(livingEntities::getValue);

	public Hitboxes() {
		super(EncryptedString.of("Hitboxes"),
				EncryptedString.of("Draws expanded hitbox guides around nearby valid entities"), -1,
				Category.COMBAT);
		addSettings(playerExpansion, livingEntities, entityExpansion);
	}

	@Override public void onEnable() { eventManager.add(GameRenderListener.class, this); }
	@Override public void onDisable() { eventManager.remove(GameRenderListener.class, this); }

	@Override public void onGameRender(GameRenderEvent event) {
		if (mc.player == null || mc.level == null) return;
		double radius = mc.player.entityInteractionRange() + 3;
		for (Entity entity : mc.level.getEntities(mc.player, mc.player.getBoundingBox().inflate(radius))) {
			float amount = expansion(entity);
			if (amount > 0) RenderUtils.renderBoxOutline(Backtrack.getRealBox(entity, event.delta).inflate(amount),
					OUTLINE, 1.5F);
		}
	}

	private float expansion(Entity entity) {
		if (entity instanceof Player player)
			return WorldUtils.isValidCombatPlayer(player) ? playerExpansion.getValueFloat() : 0.0F;
		if (livingEntities.getValue() && entity instanceof LivingEntity living
				&& living.isAlive() && !living.isRemoved()) return entityExpansion.getValueFloat();
		return 0.0F;
	}
}
