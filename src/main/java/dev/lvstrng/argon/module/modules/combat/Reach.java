package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.utils.RenderUtils;
import java.awt.Color;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.WorldUtils;
import net.minecraft.world.entity.player.Player;

import java.util.concurrent.ThreadLocalRandom;

/** Extends the local player's entity interaction range when its filters pass. */
public final class Reach extends Module implements WorldStateResettable, GameRenderListener {
    private final MinMaxSetting reach = new MinMaxSetting(
            EncryptedString.of("Reach (Blocks)"), 3, 6, .05, 3.1, 3.3);
    private final BooleanSetting weaponOnly = new BooleanSetting(EncryptedString.of("Weapon only"), false);
    private final BooleanSetting movingOnly = new BooleanSetting(EncryptedString.of("Moving only"), false);
    private final BooleanSetting sprintOnly = new BooleanSetting(EncryptedString.of("Sprint only"), false);

    private Player sampledPlayer;
    private int sampledTick = Integer.MIN_VALUE;
    private double sampledReach;

    public Reach() {
        super(EncryptedString.of("Reach"), EncryptedString.of("Shows the configured reach as a world-space guide"), -1, Category.COMBAT);
        addSettings(reach, weaponOnly, movingOnly, sprintOnly);
    }

    public void onEnable() {
		eventManager.add(GameRenderListener.class, this);
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (mc.player == null || mc.gui.screen() != null || mc.level == null) return;
		double distance = previewReach(mc.player.entityInteractionRange());
		if (distance <= 0) return;
		var eye = mc.player.getEyePosition(event.delta);
		var end = eye.add(mc.player.getViewVector(event.delta).scale(distance));
		RenderUtils.renderBoxOutline(net.minecraft.world.phys.AABB.ofSize(end, 0.12, 0.12, 0.12), MARKER, 1.5F);
	}

	private static final Color MARKER = new Color(151, 112, 255, 210);

	private double previewReach(double vanillaReach) {
        if (!isEnabled() || mc.player == null || mc.level == null) {
            return 0;
        }
        if (weaponOnly.getValue() && !WorldUtils.isWeapon(mc.player.getMainHandItem())) {
            return 0;
        }
        if (movingOnly.getValue() && mc.player.input.getMoveVector().lengthSquared() == 0) {
            return 0;
        }
        if (sprintOnly.getValue() && !mc.player.isSprinting()) {
            return 0;
        }

        // The reach mixin can query this value more than once for one attack. Keep
        // the randomized choice stable for the whole player tick so targeting and
        // the subsequent interaction cannot disagree about the effective range.
        if (sampledPlayer != mc.player || sampledTick != mc.player.tickCount) {
            sampledPlayer = mc.player;
            sampledTick = mc.player.tickCount;
            sampledReach = reach.getMinValue() == reach.getMaxValue()
                    ? reach.getMinValue()
                    : ThreadLocalRandom.current().nextDouble(reach.getMinValue(), reach.getMaxValue());
        }
        double vanillaBonus = Math.max(0, vanillaReach - Player.DEFAULT_ENTITY_INTERACTION_RANGE);
        return sampledReach + vanillaBonus;
    }

    @Override
    public void onDisable() {
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
        sampledPlayer = null;
        sampledTick = Integer.MIN_VALUE;
		sampledReach = 0.0D;
    }
}
