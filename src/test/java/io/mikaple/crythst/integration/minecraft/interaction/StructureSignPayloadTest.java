package io.mikaple.crythst.integration.minecraft.interaction;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.SignTextSlot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StructureSignPayloadTest {
    @Test
    void updatePayloadAlwaysCarriesFourValidatedLines() {
        final StructureSignUpdatePayload payload = new StructureSignUpdatePayload(
                7L, -3, 4, 9, null, List.of("one", "two"));

        assertEquals(SignTextSlot.FRONT, payload.slot());
        assertEquals(List.of("one", "two", "", ""), payload.lines());
        assertEquals(-3, payload.voxelX());
        assertEquals(4, payload.voxelY());
        assertEquals(9, payload.voxelZ());
    }

    @Test
    void updatePayloadRejectsNegativeBodyIds() {
        assertThrows(IllegalArgumentException.class,
                () -> new StructureSignUpdatePayload(-1L, 0, 0, 0,
                        SignTextSlot.FRONT, List.of()));
    }

    @Test
    void openPayloadDefensivelyCopiesTheSignData() {
        final CompoundTag data = new CompoundTag();
        data.putString("id", "minecraft:sign");
        final StructureSignOpenPayload payload = new StructureSignOpenPayload(
                7L, -3, 4, 9, null, 12,
                new BlockPos(10, 20, 30), data);

        assertNotSame(data, payload.signData());
        assertEquals("minecraft:sign", payload.signData().getStringOr("id", ""));
        assertEquals(SignTextSlot.FRONT, payload.slot());
        assertEquals(new BlockPos(10, 20, 30), payload.worldPos());
    }
}
