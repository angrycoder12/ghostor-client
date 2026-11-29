package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import net.minecraft.world.entity.player.Player;

/** Shared team protection used by automated combat target validation. */
public final class Teams extends Module {
	private final BooleanSetting scoreboardTeam = new BooleanSetting("Scoreboard Team", true);
	private final BooleanSetting teamColor = new BooleanSetting("Team Color", true);

	public Teams() {
		super(EncryptedString.of("Teams"),
				EncryptedString.of("Prevents combat modules from targeting teammates"), -1, Category.MISC);
		addSettings(scoreboardTeam, teamColor);
	}

	public boolean isTeammate(Player player) {
		if (!isEnabled() || mc.player == null || player == null || player == mc.player) return false;
		if (scoreboardTeam.getValue() && mc.player.getTeam() != null && player.getTeam() != null
				&& mc.player.isAlliedTo(player)) return true;
		return teamColor.getValue() && mc.player.getTeam() != null && player.getTeam() != null
				&& mc.player.getTeam().getColor().isPresent() && player.getTeam().getColor().isPresent()
				&& mc.player.getTeam().getColor().get() == player.getTeam().getColor().get();
	}
}
