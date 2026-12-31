package mineboost.mixin;

import mineboost.Config;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.decoration.painting.PaintingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderManager.class)
public class EntityRenderManagerMixin {
    // Text displays and named armor stands stay visible: the mine timer is a hologram
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void mineBoost$hide(E entity, Frustum frustum, double x, double y, double z,
                                                   CallbackInfoReturnable<Boolean> cir) {
        Config c = Config.get();
        if (!c.active()) return;
        boolean player = c.enabled && c.hidePlayers && entity instanceof PlayerEntity
                && entity != MinecraftClient.getInstance().player;
        boolean drop = c.hideDrops && (entity instanceof ItemEntity || entity instanceof ExperienceOrbEntity);
        boolean stand = (c.boxPvp || c.hidePlayers) && entity instanceof ArmorStandEntity && !entity.hasCustomName();
        // Box PvP: mobs and wall decor are not needed; projectiles and holograms stay
        boolean extra = c.boxPvp && (entity instanceof MobEntity
                || entity instanceof ItemFrameEntity || entity instanceof PaintingEntity);
        if (player || drop || stand || extra) cir.setReturnValue(false);
    }
}
