package io.mikaple.crythst.mixin;

import io.mikaple.crythst.integration.minecraft.interaction.StructureSignInteraction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Redirects vanilla sign-editor requests for signs that live in an auxiliary
 * void level to the structure-aware custom payload.
 *
 * <p>{@code SignBlock#openTextEdit} is also used by {@code setPlacedBy}, so a
 * sign placed into a structure would otherwise send
 * {@code ClientboundOpenSignEditorPacket} with an auxiliary coordinate and the
 * client could not resolve a block entity there.</p>
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerOpenSignMixin {
    @Inject(method = "openTextEdit", at = @At("HEAD"), cancellable = true)
    private void crythst$openStructureSign(SignBlockEntity sign, SignTextSlot slot,
                                           CallbackInfo callback) {
        final ServerPlayer player = (ServerPlayer) (Object) this;
        if (StructureSignInteraction.tryOpenAuxiliarySign(player, sign, slot)) {
            callback.cancel();
        }
    }
}
