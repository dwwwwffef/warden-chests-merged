package wardenchests;

import net.minecraft.world.HeightLimitView;

/** Height limits are always read from the world itself (overworld 1.21.11: -64..319). */
final class WorldBounds {
    private WorldBounds() {
    }

    static boolean contains(HeightLimitView world, int y) {
        return world == null || y >= world.getBottomY() && y <= world.getTopYInclusive();
    }
}
