package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.EntityAttackListener;
import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.utils.RenderUtils;
import java.awt.Color;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;

public final class CrystalOptimizer extends Module implements EntityAttackListener, GameRenderListener, WorldStateResettable {
	private static final Color PENDING = new Color(221, 185, 101, 210);
	private EndCrystal pending;
	private int expires;

	public CrystalOptimizer() {
		super("Crystal Optimizer", "Briefly marks an attacked crystal while waiting for the server", -1, Category.COMBAT);
	}

	@Override public void onEnable() {
		eventManager.add(EntityAttackListener.class, this);
		eventManager.add(GameRenderListener.class, this);
	}

	@Override public void onDisable() {
		eventManager.remove(EntityAttackListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
	}

	@Override public void onEntityAttack(EntityAttackEvent event) {
		if (mc.player != null && event.target instanceof EndCrystal crystal) {
			pending = crystal;
			expires = mc.player.tickCount + 6;
		}
	}

	@Override public void onGameRender(GameRenderEvent event) {
		if (pending == null) return;
		if (mc.player == null || pending.level() != mc.level || pending.isRemoved() || mc.player.tickCount >= expires) {
			resetWorldState();
			return;
		}
		RenderUtils.renderBoxOutline(pending.getBoundingBox(), PENDING, 1.5F);
	}

	@Override public void resetWorldState() { pending = null; }
}
