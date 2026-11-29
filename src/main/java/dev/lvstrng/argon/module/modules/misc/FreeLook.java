package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.utils.EncryptedString;
import net.minecraft.util.Mth;

/** Decouples camera look from the local player's packet-facing rotation. */
public final class FreeLook extends Module implements WorldStateResettable {
	private static FreeLook active;
	private float cameraYaw;
	private float cameraPitch;
	private boolean initialized;

	public FreeLook() {
		super(EncryptedString.of("Free Look"),
				EncryptedString.of("Rotates the camera without changing your player direction"), -1,
				Category.MISC);
	}

	@Override
	public void onEnable() {
		active = this;
		initialize();
	}

	@Override
	public void onDisable() {
		if (active == this) active = null;
		initialized = false;
	}

	public static FreeLook enabledInstance() {
		return active != null && active.isEnabled() ? active : null;
	}

	public void turn(double horizontal, double vertical) {
		initialize();
		cameraPitch = Mth.clamp(cameraPitch + (float) vertical * 0.15F, -90.0F, 90.0F);
		cameraYaw += (float) horizontal * 0.15F;
	}

	public float cameraYaw() {
		initialize();
		return cameraYaw;
	}

	public float cameraPitch() {
		initialize();
		return cameraPitch;
	}

	private void initialize() {
		if (initialized || mc.player == null) return;
		cameraYaw = mc.player.getYRot();
		cameraPitch = mc.player.getXRot();
		initialized = true;
	}

	@Override
	public void resetWorldState() {
		initialized = false;
	}
}
