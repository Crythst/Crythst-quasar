package io.mikaple.crythst.mixin.client;

import io.mikaple.crythst.integration.fabric.client.CrythstDebugEntries;
import io.mikaple.crythst.integration.fabric.client.CrythstPhysicsDebugRenderer;
import io.mikaple.crythst.integration.fabric.client.PlayerObbDebugRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.renderer.debug.DebugRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Adds Quasar physics debug renderers to the vanilla debug renderer list. */
@Mixin(DebugRenderer.class)
public abstract class QuasarDebugRendererMixin {
    @Shadow
    @Final
    private List<DebugRenderer.SimpleDebugRenderer> renderers;

    @Inject(method = "refreshRendererList", at = @At("TAIL"))
    private void crythst$addPhysicsRenderers(CallbackInfo ci) {
        final Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        if (minecraft.debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES)) {
            this.renderers.add(new PlayerObbDebugRenderer());
        }
        if (CrythstDebugEntries.anyRendererEnabled(minecraft.debugEntries)) {
            this.renderers.add(new CrythstPhysicsDebugRenderer());
        }
    }
}
