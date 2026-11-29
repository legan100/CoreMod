package de.niconagel.coremod.mixin;

import com.blockwelt.modernrailroading.platform.neoforge_1_21_1.common.packet.NetMessageDriveTrain;
import com.blockwelt.modernrailroading.platform.neoforge_1_21_1.server.packet.ServerPackets;
import de.niconagel.coremod.api.Permissions;
import de.niconagel.coremod.permission.PermissionManager;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Verhindert, dass Passagiere ohne Fahrrecht (z.B. Gäste) einen Zug über die Steuerungstasten beeinflussen.
 */
@Mixin(value = ServerPackets.class, remap = false)
public abstract class ServerPacketsMixin {

    @Inject(method = "driveTrain", at = @At("HEAD"), cancellable = true)
    private static void coremod$requireDrivePermission(NetMessageDriveTrain message, IPayloadContext context, CallbackInfo ci) {
        if (PermissionManager.isDenied(context.player(), Permissions.MR_DRIVE)) {
            ci.cancel();
        }
    }
}
