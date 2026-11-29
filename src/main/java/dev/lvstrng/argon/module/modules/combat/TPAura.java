package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.modules.combat.tpaura.TeleportPathfinder;
import dev.lvstrng.argon.module.setting.*;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import java.awt.Color;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Advisory path only. The game owns player movement and attacks. */
public final class TPAura extends Module implements TickListener, GameRenderListener, WorldStateResettable {
	private final NumberSetting range = new NumberSetting("Range", 5.0D, 250.0D, 95.0D, 1.0D);
	private final NumberSetting attackRange = new NumberSetting("Attack Range", 3.0D, 5.0D, 4.2D, 0.1D);
	private final NumberSetting stepDistance = new NumberSetting("Step Distance", 0.5D, 7.0D, 3.0D, 0.1D);
	private final NumberSetting maximumCost = new NumberSetting("Maximum Cost", 50.0D, 500.0D, 250.0D, 5.0D)
			.setDescription("Rejects paths whose A* cost exceeds this budget, even when a target is within Range");
	private final NumberSetting maximumNodes = new NumberSetting("Max Path Nodes", 50.0D, 2000.0D, 500.0D, 50.0D);
	private final BooleanSetting allowDiagonal = new BooleanSetting("Allow Diagonal", false);
	private final BooleanSetting throughWalls = new BooleanSetting("Through Walls", true);
	private final ModeSetting<TargetPriority> targetPriority = new ModeSetting<>(
			"Target Priority", TargetPriority.HurtTime, TargetPriority.class);
		private final BooleanSetting renderPath = new BooleanSetting("Render Path", true);
	private final ColorSetting pathColor = new ColorSetting("Path Color", new Color(151, 112, 255, 230));
	private final BooleanSetting renderTarget = new BooleanSetting("Render Target", true);
	private final ColorSetting targetColor = new ColorSetting("Target Color", new Color(255, 75, 112, 220));
	private Player target;
	private Vec3 start;
	private List<Vec3> path = List.of();
	private int refresh;

	public TPAura() {
		super("TPAura", "Previews a route to a nearby combat target", -1, Category.COMBAT);
		addSettings(range, attackRange, stepDistance, maximumCost, maximumNodes, allowDiagonal, throughWalls,
				targetPriority, renderPath, pathColor.visibleWhen(renderPath::getValue),
				renderTarget, targetColor.visibleWhen(renderTarget::getValue));
	}

	@Override public void onEnable() {
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
	}

	@Override public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
	}

	@Override public void resetWorldState() {
		target = null;
		start = null;
		path = List.of();
		refresh = 0;
	}

	private boolean valid(Player player) {
		return player != null && player.level() == mc.level && WorldUtils.isValidCombatAttackTarget(player)
				&& mc.player.distanceToSqr(player) <= range.getValue() * range.getValue()
				&& (throughWalls.getValue() || mc.player.hasLineOfSight(player));
	}

	@Override public void onTick() {
		if (mc.player == null || mc.level == null || !mc.player.isAlive() || mc.player.isSpectator()
				|| mc.gui.screen() != null || (!renderPath.getValue() && !renderTarget.getValue())) {
			resetWorldState();
			return;
		}
		if (target != null && !valid(target)) resetWorldState();
		if (refresh-- > 0) return;
		refresh = 9;
		Comparator<Player> distance = Comparator.comparingDouble(mc.player::distanceToSqr);
		Comparator<Player> order = switch (targetPriority.getMode()) {
			case Distance -> distance;
			case Health -> Comparator.comparingDouble(Player::getHealth).thenComparing(distance);
			case HurtTime -> Comparator.<Player>comparingInt(p -> p.hurtTime).thenComparing(distance);
		};
		target = mc.level.players().stream().filter(this::valid).min(order).orElse(null);
		path = List.of();
		if (target == null || !renderPath.getValue()) return;
		start = mc.player.position();
		var finder = new TeleportPathfinder(mc.level, mc.player);
		var nodes = finder.find(BlockPos.containing(start), target.blockPosition(), maximumNodes.getValueInt(),
				maximumCost.getValue(), allowDiagonal.getValue(), true, attackRange.getValue());
		path = finder.packetPath(start, nodes, stepDistance.getValue(), maximumNodes.getValueInt());
	}

	@Override public void onGameRender(GameRenderEvent event) {
		if (target == null || mc.player == null || !valid(target)) return;
		if (renderTarget.getValue()) RenderUtils.renderBoxOutline(Backtrack.getRealBox(target, event.delta),
				targetColor.getColor(), 1.5F, true);
		if (!renderPath.getValue()) return;
		Vec3 from = start;
		for (Vec3 to : path) {
			RenderUtils.renderLine(pathColor.getColor(), from, to, 1.5F, true);
			from = to;
		}
	}

	public enum TargetPriority { HurtTime, Distance, Health }
}
