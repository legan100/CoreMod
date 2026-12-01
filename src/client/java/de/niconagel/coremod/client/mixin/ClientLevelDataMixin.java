package de.niconagel.coremod.client.mixin;

import de.niconagel.coremod.client.EigeneZeit;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Verhindert, dass direkte Aufrufe auf {@link ClientLevel.ClientLevelData#setDayTime(long)}
 * bei aktiver {@link EigeneZeit} kurzzeitig die Serverzeit setzen.
 */
@Mixin(ClientLevel.ClientLevelData.class)
public abstract class ClientLevelDataMixin {

    @ModifyVariable(method = "setDayTime(J)V", at = @At("HEAD"), argsOnly = true)
    private long coremod$overrideClientLevelDataDayTime(long dayTime) {
        return EigeneZeit.onSetDayTime(dayTime);
    }
}
