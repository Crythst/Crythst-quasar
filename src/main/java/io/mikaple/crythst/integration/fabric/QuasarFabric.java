package io.mikaple.crythst.integration.fabric;

import io.mikaple.crythst.Crythst;
import io.mikaple.crythst.api.module.CrythstModule;
import io.mikaple.crythst.api.module.CrythstModules;
import io.mikaple.crythst.config.CrythstConfig;
import io.mikaple.crythst.integration.create.CreateCompat;
import io.mikaple.crythst.integration.fabric.network.StructureSync;
import io.mikaple.crythst.integration.minecraft.MinecraftPhysics;
import io.mikaple.crythst.integration.minecraft.PhysicsTicker;
import io.mikaple.crythst.integration.minecraft.blueprint.BlueprintCommand;
import io.mikaple.crythst.integration.minecraft.buoyancy.BuoyancyManager;
import io.mikaple.crythst.integration.minecraft.interaction.StructureInteractionEvents;
import io.mikaple.crythst.integration.minecraft.mass.BlockMassReload;
import io.mikaple.crythst.integration.minecraft.storage.StructurePersistence;
import io.mikaple.crythst.physics.portal.PortalManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

/**
 * Common Fabric entrypoint for the Quasar physics library when loaded as a
 * Fabric mod on top of Crythst-lib.
 */
public final class QuasarFabric implements ModInitializer {
    public static final String MOD_ID = "crythst_quasar";

    @Override
    public void onInitialize() {
        final CrythstConfig config = CrythstFabric.config();
        MinecraftPhysics.init(config);
        BlockMassReload.register();
        BuoyancyManager.register();
        StructureInteractionEvents.registerCommon();
        StructurePersistence.register();
        CreateCompat.register();
        StructureSync.registerCommon();
        PhysicsTicker.register();
        PortalManager.register();
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> MinecraftPhysics.closeAll());
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> {
            CrythstCommand.register(dispatcher, buildContext, selection);
            if (CrythstModules.isEnabled(CrythstModule.BLUEPRINT)) {
                BlueprintCommand.register(dispatcher, buildContext, selection);
            }
        });
        Crythst.LOGGER.info("Crythst Quasar initialised (backend available: {})",
                MinecraftPhysics.available());
    }
}
