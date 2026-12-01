package de.niconagel.coremod.permission;

import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.entity.Entity;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.extent.NullExtent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import de.niconagel.coremod.api.Job;
import de.niconagel.coremod.api.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldEditIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void buildZoneExtentAllowsInsideAndBlocksOutsideWithSingleWarning() throws WorldEditException {
        List<BlockVector3> placed = new ArrayList<>();
        List<BlockVector3> biomes = new ArrayList<>();
        List<Location> spawned = new ArrayList<>();

        Entity insideEntity = stubEntity(5, 64, 5);
        Entity outsideEntity = stubEntity(25, 64, 5);

        Extent delegate = new NullExtent() {
            @Override
            public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block) {
                placed.add(position);
                return true;
            }

            @Override
            public boolean setBiome(BlockVector3 position, BiomeType biome) {
                biomes.add(position);
                return true;
            }

            @Override
            public Entity createEntity(Location location, BaseEntity entity) {
                spawned.add(location);
                return insideEntity;
            }

            @Override
            public List<Entity> getEntities() {
                return List.of(insideEntity, outsideEntity);
            }

            @Override
            public List<Entity> getEntities(Region region) {
                return List.of(insideEntity, outsideEntity);
            }
        };

        AtomicInteger warnings = new AtomicInteger();
        WorldEditIntegration.BuildZoneExtent extent = new WorldEditIntegration.BuildZoneExtent(
                delegate,
                (x, z) -> x >= 0 && x <= 10 && z >= 0 && z <= 10,
                warnings::incrementAndGet
        );

        assertTrue(extent.setBlock(BlockVector3.at(5, 70, 5), (BlockState) null));
        assertFalse(extent.setBlock(BlockVector3.at(11, 70, 5), (BlockState) null));
        assertFalse(extent.setBlock(BlockVector3.at(-1, 70, 5), (BlockState) null));
        assertEquals(List.of(BlockVector3.at(5, 70, 5)), placed);
        assertEquals(1, warnings.get());

        BiomeType testBiome = new BiomeType("minecraft:plains");
        assertTrue(extent.setBiome(BlockVector3.at(10, 64, 10), testBiome));
        assertFalse(extent.setBiome(BlockVector3.at(10, 64, 11), testBiome));
        assertEquals(List.of(BlockVector3.at(10, 64, 10)), biomes);

        assertNotNull(extent.createEntity(new Location(delegate, 2, 64, 2), null));
        assertNull(extent.createEntity(new Location(delegate, 15, 64, 2), null));
        assertEquals(1, spawned.size());

        CuboidRegion region = new CuboidRegion(BlockVector3.at(0, 0, 0), BlockVector3.at(30, 100, 30));
        assertEquals(List.of(insideEntity), extent.getEntities());
        assertEquals(List.of(insideEntity), extent.getEntities(region));
    }

    @Test
    void builderDefaultsIncludeWorldEditBuildingPermissionsWithoutAdminNodes() {
        PermissionManager.load(tempDir.resolve("roles.json"), tempDir.resolve("jobs.json"));
        Set<String> builderPerms = PermissionManager.getPermissions(Job.BUILDER);

        assertTrue(Permissions.matches(builderPerms, "worldedit.wand"));
        assertTrue(Permissions.matches(builderPerms, "worldedit.region.set"));
        assertTrue(Permissions.matches(builderPerms, "worldedit.clipboard.paste"));
        assertTrue(Permissions.matches(builderPerms, "worldedit.brush.sphere"));
        assertTrue(Permissions.matches(builderPerms, "worldedit.history.undo"));

        assertFalse(Permissions.matches(builderPerms, Permissions.BUILD_ANYWHERE));
        assertFalse(Permissions.matches(builderPerms, "worldedit.delchunks"));
        assertFalse(Permissions.matches(builderPerms, "worldedit.reload"));
        assertFalse(Permissions.matches(builderPerms, "worldedit.butcher"));
        assertFalse(Permissions.matches(builderPerms, "worldedit.scripting.execute"));
    }

    private static Entity stubEntity(double x, double y, double z) {
        Location loc = new Location(new NullExtent(), x, y, z);
        return new Entity() {
            @Override
            public Extent getExtent() {
                return loc.getExtent();
            }

            @Override
            public Location getLocation() {
                return loc;
            }

            @Override
            public boolean setLocation(Location location) {
                return false;
            }

            @Override
            public BaseEntity getState() {
                return null;
            }

            @Override
            public boolean remove() {
                return false;
            }

            @Nullable
            @Override
            public <T> T getFacet(Class<? extends T> cls) {
                return null;
            }
        };
    }
}
