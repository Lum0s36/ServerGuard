package dev.lum0s36.serverguard;

import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;

/**
 * Permissions of a ServerGuard admin: everything, like the server console. A marker type of its
 * own so that a command source can be told apart from a real operator of level 4, also after
 * `/execute as` (which keeps the permissions of whoever started the command).
 */
public final class AdminPermissions implements LevelBasedPermissionSet {
	public static final AdminPermissions INSTANCE = new AdminPermissions();

	private AdminPermissions() {
	}

	@Override
	public PermissionLevel level() {
		return PermissionLevel.OWNERS;
	}

	@Override
	public boolean hasPermission(Permission permission) {
		return true;
	}
}
