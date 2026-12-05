package io.github.realgrond.dimensionalworld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.realgrond.dimensionalworld.common.world.DWTravel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
public abstract class EntityTeleportMixin {

    @WrapOperation(
            method = "teleportCrossDimension",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;ejectPassengers()V")
    )
    private void dimensionalworld$detachInPlace(Entity vehicle, Operation<Void> ejectPassengers,
                                               @Local(argsOnly = true) TeleportTransition transition) {
        if (transition.postTeleportTransition() instanceof DWTravel.PortalArrival) {
            // LivingEntity.stopRiding can move a passenger before vanilla computes its transfer
            // offset. Keep the exact position that DWTravel checked and still detach normally.
            for (Entity passenger : vehicle.getPassengers()) {
                passenger.removeVehicle();
            }
        } else {
            ejectPassengers.call(vehicle);
        }
    }
}
