package dev.lvstrng.argon.module.modules.render;

import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ColorSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.utils.combat.PearlPathPredictor;
import dev.lvstrng.argon.utils.combat.PearlPathPredictor.Prediction;
import java.awt.Color;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Predicts the remaining path and landing point of already-thrown ender pearls. */
public final class PearlPrediction extends Module implements GameRenderListener, WorldStateResettable {
	private static final int MAX_RENDER_SEGMENTS = 200;
	private final BooleanSetting ownPearls = new BooleanSetting("Own Pearls", true);
	private final BooleanSetting otherPearls = new BooleanSetting("Other Pearls", true);
	private final NumberSetting range = new NumberSetting("Range", 16, 256, 96, 8);
	private final NumberSetting maxSteps = new NumberSetting("Maximum Steps", 20, 400, 200, 10);
	private final NumberSetting thickness = new NumberSetting("Line Thickness", 1, 8, 2, 1);
	private final ColorSetting lineColor = new ColorSetting("Line Color", new Color(118, 88, 255, 210));
	private final BooleanSetting impactMarker = new BooleanSetting("Impact Marker", true);
	private final ColorSetting impactColor = new ColorSetting("Impact Color", new Color(170, 118, 255, 105))
			.visibleWhen(impactMarker::getValue);
	private final BooleanSetting throughWalls = new BooleanSetting("Through Walls", false);

	private final Map<Integer, Prediction> paths = new HashMap<>();
	private Object cachedLevel;
	private long cachedGameTime = Long.MIN_VALUE;

	public PearlPrediction() {
		super(EncryptedString.of("Pearl Prediction"),
				EncryptedString.of("Shows where active ender pearls are predicted to land"), -1,
				Category.RENDER);
		addSettings(ownPearls, otherPearls, range, maxSteps, thickness, lineColor,
				impactMarker, impactColor, throughWalls);
	}

	@Override
	public void onEnable() {
		eventManager.add(GameRenderListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (mc.player == null || mc.level == null || mc.gui.screen() != null) return;
		refreshPaths();
		for (Prediction path : paths.values()) render(path);
	}

	private void refreshPaths() {
		long gameTime = mc.level.getGameTime();
		if (cachedLevel == mc.level && cachedGameTime == gameTime) return;
		cachedLevel = mc.level;
		cachedGameTime = gameTime;
		Set<Integer> seen = new HashSet<>();
		double maxDistanceSquared = range.getValue() * range.getValue();
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof ThrownEnderpearl pearl) || !pearl.isAlive()
					|| pearl.distanceToSqr(mc.player) > maxDistanceSquared) continue;
			boolean own = pearl.getOwner() == mc.player;
			if ((own && !ownPearls.getValue()) || (!own && !otherPearls.getValue())) continue;
			seen.add(pearl.getId());
			Prediction prediction = PearlPathPredictor.predict(pearl, maxSteps.getValueInt());
			if (prediction != null) paths.put(pearl.getId(), prediction);
		}
		paths.keySet().removeIf(id -> !seen.contains(id));
	}

	private void render(Prediction path) {
		if (path.points().size() < 2) return;
		int last = path.points().size() - 1;
		int stride = Math.max(1, (int) Math.ceil(last / (double) MAX_RENDER_SEGMENTS));
		int previous = 0;
		for (int index = stride; index <= last; index += stride) {
			int current = Math.min(index, last);
			RenderUtils.renderLine(lineColor.getColor(), path.points().get(previous), path.points().get(current),
					thickness.getValueFloat(), throughWalls.getValue());
			previous = current;
		}
		if (previous < last) RenderUtils.renderLine(lineColor.getColor(), path.points().get(previous),
				path.points().get(last), thickness.getValueFloat(), throughWalls.getValue());
		if (!impactMarker.getValue() || path.impact() == null || path.impact().getType() == HitResult.Type.MISS) return;
		Vec3 point = path.impact().getLocation();
		AABB marker = new AABB(point.x - 0.18D, point.y - 0.18D, point.z - 0.18D,
				point.x + 0.18D, point.y + 0.18D, point.z + 0.18D);
		Color fill = impactColor.getColor();
		RenderUtils.renderFilledBox(marker, fill, throughWalls.getValue());
		RenderUtils.renderBoxOutline(marker,
				new Color(fill.getRed(), fill.getGreen(), fill.getBlue(), Math.max(160, fill.getAlpha())),
				Math.max(1.0F, thickness.getValueFloat()), throughWalls.getValue());
	}

	@Override
	public void resetWorldState() {
		paths.clear();
		cachedLevel = null;
		cachedGameTime = Long.MIN_VALUE;
	}

}
