package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.ButtonListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.utils.EncryptedString;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import org.lwjgl.glfw.GLFW;

public final class MiddleClickFriend extends Module implements ButtonListener {
	public MiddleClickFriend() {
		super(EncryptedString.of("Middle Click Friend"),
				EncryptedString.of("Middle-click a player to add or remove them as a friend"), -1,
				Category.MISC);
	}

	@Override
	public void onEnable() {
		eventManager.add(ButtonListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(ButtonListener.class, this);
	}

	@Override
	public void onButtonPress(ButtonEvent event) {
		if (event.button != GLFW.GLFW_MOUSE_BUTTON_MIDDLE || event.action != GLFW.GLFW_PRESS
				|| mc.level == null || mc.player == null || mc.gui.screen() != null
				|| !(mc.hitResult instanceof EntityHitResult hit)
				|| !(hit.getEntity() instanceof Player player) || player == mc.player) return;
		if (Argon.INSTANCE.getFriendManager().isFriend(player))
			Argon.INSTANCE.getFriendManager().removeFriend(player);
		else Argon.INSTANCE.getFriendManager().addFriend(player);
	}
}
