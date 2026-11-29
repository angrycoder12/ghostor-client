package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.EntityAttackListener;
import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.*;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import java.awt.Color;
import java.util.ArrayDeque;
import java.util.Comparator;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class Backtrack extends Module implements EntityAttackListener, TickListener, GameRenderListener, WorldStateResettable {
	private final NumberSetting delay = new NumberSetting(
			EncryptedString.of("Delay (ms)"), 0, 10_000, 150, 5);
	private final NumberSetting range = new NumberSetting(
			EncryptedString.of("Range"), 1, 8, 4.5, 0.1);
	private final BooleanSetting onlyCombat = new BooleanSetting(
			EncryptedString.of("Only Combat"), true);
	private final BooleanSetting renderHistory = new BooleanSetting(
			EncryptedString.of("Render History"), true);
	private final ColorSetting historyColor = new ColorSetting(
			EncryptedString.of("History Color"), new Color(139, 99, 255, 210));
	private final NumberSetting historyLimit = new NumberSetting(
			EncryptedString.of("Max History Samples"), 16, 2048, 256, 16);

		private final ArrayDeque<Sample> history = new ArrayDeque<>();
	private Player tracked;
	private Player lastAttacked;
	private long lastAttackAt;
	private record Sample(long time, AABB box) {}

	public Backtrack() {
		super("Backtrack", "Displays the past position of a nearby player", -1, Category.COMBAT);
		addSettings(delay, range, onlyCombat, renderHistory, historyColor, historyLimit);
	}

	@Override public void onEnable() {
		eventManager.add(EntityAttackListener.class, this);
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
	}

	@Override public void onDisable() {
		eventManager.remove(EntityAttackListener.class, this);
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
	}

	@Override public void resetWorldState() {
		history.clear();
		tracked = null;
		lastAttacked = null;
		lastAttackAt = 0;
	}

	@Override public void onEntityAttack(EntityAttackEvent event) {
		if (event.target instanceof Player p && valid(p)) {
			lastAttacked = p;
			lastAttackAt = System.nanoTime();
		}
	}

	private boolean valid(Player p) {
		return mc.player != null && p != null && p.level() == mc.level && WorldUtils.isValidCombatAttackTarget(p)
				&& mc.player.distanceToSqr(p) <= range.getValue() * range.getValue();
	}

	@Override public void onTick() {
		if (mc.player == null || mc.level == null || !mc.player.isAlive()) {
			resetWorldState();
			return;
		}
		long now = System.nanoTime();
		if (!valid(lastAttacked) || now - lastAttackAt > Math.max(1500, delay.getValueLong() + 250) * 1_000_000L)
			lastAttacked = null;
		Player next = lastAttacked;
		if (next == null && !onlyCombat.getValue()) next = mc.level.players().stream().filter(this::valid)
				.min(Comparator.comparingDouble(mc.player::distanceToSqr)).orElse(null);
		if (tracked != next) history.clear();
		tracked = next;
		if (next == null) return;
		long cutoff = now - delay.getValueLong() * 1_000_000L;
		while (!history.isEmpty() && (history.getFirst().time() < cutoff || history.size() >= historyLimit.getValueInt()))
			history.removeFirst();
		history.addLast(new Sample(now, next.getBoundingBox()));
	}

	@Override public void onGameRender(GameRenderEvent event) {
		if (renderHistory.getValue() && valid(tracked) && !history.isEmpty())
			RenderUtils.renderBoxOutline(history.getFirst().box(), historyColor.getColor(), 1.5F);
	}

	public static AABB getHittableBox(Entity entity, float delta) {
		if (entity == null) return null;
		return entity.getBoundingBox().move(entity.getPosition(delta).subtract(entity.position()));
	}

	public static AABB getRealBox(Entity entity, float delta) {
		return getHittableBox(entity, delta);
	}
}
