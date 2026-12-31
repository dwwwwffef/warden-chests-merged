package pvpboost.mixin;

import pvpboost.Config;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.decoration.painting.PaintingEntity;
import net.minecraft.entity.mob.MobEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderManager.class)
public class EntityRenderManagerMixin {
    // Players, projectiles, TNT and holograms are never hidden
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void pvpBoost$hide(E entity, Frustum frustum, double x, double y, double z,
                                                  CallbackInfoReturnable<Boolean> cir) {
        Config c = Config.get();
        if (!c.enabled) return;
        boolean drop = c.hideDrops && (entity instanceof ItemEntity || entity instanceof ExperienceOrbEntity);
        boolean extra = c.hideExtras && (entity instanceof MobEntity
                || entity instanceof ItemFrameEntity || entity instanceof PaintingEntity
                || (entity instanceof ArmorStandEntity && !entity.hasCustomName()));
        if (drop || extra) cir.setReturnValue(false);
    }
}
