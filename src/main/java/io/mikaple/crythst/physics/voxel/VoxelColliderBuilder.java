package io.mikaple.crythst.physics.voxel;

import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.physics.material.PhysicsMaterial;
import io.mikaple.crythst.physics.portal.ShapeSplitter;
import io.mikaple.crythst.physics.shape.BoxShape;
import io.mikaple.crythst.physics.shape.ConvexHullShape;
import io.mikaple.crythst.physics.shape.PhysicsShape;
import io.mikaple.crythst.physics.structure.StructureCut;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts a solid voxel grid into merged boxes plus exact mass properties.
 *
 * <p>The merge is a three-axis greedy sweep: grow along X, then Z, then Y. It
 * produces far fewer Box2d-style children than one box per block while keeping
 * the collision surface identical for axis-aligned blocks.</p>
 *
 * <p>An optional {@link VoxelColliderHooks} set can override the mass, material,
 * centre of mass or collision geometry of individual cells. Cells with a custom
 * centre of mass or custom geometry are never merged, so the override stays
 * exact; all other cells keep the normal greedy merge.</p>
 */
public final class VoxelColliderBuilder {
    /** Small bounded cache so repeated prefabs share immutable collider data. */
    private static final int CACHE_LIMIT = 128;
    private static final long CACHE_MAX_CELLS = 32_768L;
    private static final Map<ColliderKey, VoxelColliderData> CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ColliderKey, VoxelColliderData> eldest) {
                    return size() > CACHE_LIMIT;
                }
            });

    private record ColliderKey(IntBounds3 bounds, VoxelColliderOptions options,
                               long volumeHash, long hooksHash, Class<?> hooksType) {
    }

    private VoxelColliderBuilder() {
    }

    /**
     * Returns a shared collider when the volume content and hook output are
     * identical to an earlier build.
     *
     * <p>This is the preferred entry point for structures: duplicating a prefab
     * or re-indexing an unchanged structure then reuses the immutable box list,
     * mass data and cached compound shape instead of rebuilding all three.</p>
     *
     * <p>Hooks that cannot describe their state through
     * {@link VoxelColliderHooks#contentHash} fall back to a normal build.</p>
     */
    public static VoxelColliderData buildCached(VoxelVolume volume, VoxelColliderOptions options,
                                                VoxelColliderHooks hooks) {
        final VoxelColliderOptions actualOptions =
                options == null ? VoxelColliderOptions.DEFAULT : options;
        final VoxelColliderHooks actualHooks =
                hooks == null ? VoxelColliderHooks.NONE : hooks;
        final long cellCount = volume.bounds().volume();
        if (cellCount > CACHE_MAX_CELLS) {
            return build(volume, actualOptions, actualHooks);
        }
        final long hooksHash;
        if (actualHooks == VoxelColliderHooks.NONE) {
            hooksHash = 0L;
        } else {
            try {
                hooksHash = actualHooks.contentHash(volume);
            } catch (RuntimeException ignored) {
                return build(volume, actualOptions, actualHooks);
            }
            if (hooksHash == 0L) {
                return build(volume, actualOptions, actualHooks);
            }
        }
        final ColliderKey key = new ColliderKey(volume.bounds(), actualOptions,
                volume.contentHash(), hooksHash, actualHooks.getClass());
        synchronized (CACHE) {
            final VoxelColliderData cached = CACHE.get(key);
            if (cached != null) {
                return cached;
            }
            final VoxelColliderData built = build(volume, actualOptions, actualHooks);
            CACHE.put(key, built);
            return built;
        }
    }

    public static VoxelColliderData build(VoxelVolume volume) {
        return build(volume, VoxelColliderOptions.DEFAULT, VoxelColliderHooks.NONE);
    }

    public static VoxelColliderData build(VoxelVolume volume, VoxelColliderOptions options) {
        return build(volume, options, VoxelColliderHooks.NONE);
    }

    /**
     * Builds collision and mass data with per-cell overrides.
     *
     * @param hooks overrides consulted for every solid cell; use
     *              {@link VoxelColliderHooks#NONE} for the plain voxel shape
     */
    public static VoxelColliderData build(VoxelVolume volume, VoxelColliderOptions options,
                                          VoxelColliderHooks hooks) {
        final IntBounds3 bounds = volume.bounds();
        final long cellCount = bounds.volume();
        if (cellCount > options.maxCells()) {
            throw new IllegalArgumentException("Voxel volume is too large to colliderise: "
                    + cellCount + " cells (limit " + options.maxCells() + ")");
        }

        final int sizeX = bounds.sizeX();
        final int sizeZ = bounds.sizeZ();
        final boolean[] visited = new boolean[(int) cellCount];
        final List<CollisionBox> boxes = new ArrayList<>();
        final List<CustomCell> customCells = new ArrayList<>();

        for (int y = bounds.minY(); y < bounds.maxY(); y++) {
            for (int z = bounds.minZ(); z < bounds.maxZ(); z++) {
                for (int x = bounds.minX(); x < bounds.maxX(); x++) {
                    final int index = index(bounds, x, y, z);
                    if (visited[index] || !volume.isSolid(x, y, z)) {
                        continue;
                    }

                    final PhysicsMaterial material = material(volume, hooks, x, y, z);
                    final double blockMass = mass(volume, hooks, x, y, z);
                    final List<VoxelCellPart> parts = hooks.collisionParts(x, y, z, volume);
                    final Vector3dc centerOfMass = hooks.centerOfMass(x, y, z, volume);

                    if (parts != null) {
                        // Fractional geometry cannot be represented by the
                        // integer greedy box, so consume only this cell.
                        visited[index] = true;
                        customCells.add(new CustomCell(x, y, z, blockMass, parts, centerOfMass));
                        continue;
                    }

                    if (centerOfMass != null) {
                        // Keep the normal cube for collision and legacy
                        // box-list consumers, but use the hook's mass centre.
                        visited[index] = true;
                        final VoxelBox box = new VoxelBox(x, y, z, 1, 1, 1, material, blockMass);
                        boxes.add(new CollisionBox(box,
                                new Vector3d(x + centerOfMass.x(), y + centerOfMass.y(),
                                        z + centerOfMass.z())));
                        continue;
                    }

                    if (!options.greedyMerge()) {
                        visited[index] = true;
                        final VoxelBox box = new VoxelBox(x, y, z, 1, 1, 1, material, blockMass);
                        boxes.add(new CollisionBox(box, box.center()));
                        continue;
                    }

                    int extendX = 1;
                    while (x + extendX < bounds.maxX()
                            && matches(volume, visited, bounds, options, hooks,
                            x + extendX, y, z, material, blockMass)) {
                        extendX++;
                    }

                    int extendZ = 1;
                    growZ:
                    while (z + extendZ < bounds.maxZ()) {
                        for (int dx = 0; dx < extendX; dx++) {
                            if (!matches(volume, visited, bounds, options, hooks,
                                    x + dx, y, z + extendZ, material, blockMass)) {
                                break growZ;
                            }
                        }
                        extendZ++;
                    }

                    int extendY = 1;
                    growY:
                    while (y + extendY < bounds.maxY()) {
                        for (int dz = 0; dz < extendZ; dz++) {
                            for (int dx = 0; dx < extendX; dx++) {
                                if (!matches(volume, visited, bounds, options, hooks,
                                        x + dx, y + extendY, z + dz, material, blockMass)) {
                                    break growY;
                                }
                            }
                        }
                        extendY++;
                    }

                    for (int dy = 0; dy < extendY; dy++) {
                        for (int dz = 0; dz < extendZ; dz++) {
                            for (int dx = 0; dx < extendX; dx++) {
                                visited[index(bounds, x + dx, y + dy, z + dz)] = true;
                            }
                        }
                    }

                    final VoxelBox merged = new VoxelBox(x, y, z, extendX, extendY, extendZ,
                            material, blockMass);
                    boxes.add(new CollisionBox(merged, merged.center()));
                }
            }
        }

        return summarise(boxes, customCells, options.blockScale());
    }

    private static PhysicsMaterial material(VoxelVolume volume, VoxelColliderHooks hooks,
                                            int x, int y, int z) {
        final PhysicsMaterial override = hooks.material(x, y, z, volume);
        return override == null ? volume.blockMaterial(x, y, z) : override;
    }

    private static double mass(VoxelVolume volume, VoxelColliderHooks hooks, int x, int y, int z) {
        final Double override = hooks.mass(x, y, z, volume);
        final double value = override == null ? volume.blockMass(x, y, z) : override;
        return Math.max(value, 0.0);
    }

    private static boolean matches(VoxelVolume volume, boolean[] visited, IntBounds3 bounds,
                                   VoxelColliderOptions options, VoxelColliderHooks hooks,
                                   int x, int y, int z,
                                   PhysicsMaterial material, double blockMass) {
        if (!volume.isSolid(x, y, z)) {
            return false;
        }
        if (visited[index(bounds, x, y, z)]) {
            return false;
        }
        // A neighbour with its own shape/COM override must stay independent.
        if (hooks.collisionParts(x, y, z, volume) != null
                || hooks.centerOfMass(x, y, z, volume) != null) {
            return false;
        }
        if (options.mergeDifferentMaterials()) {
            return true;
        }
        return Double.compare(blockMass, mass(volume, hooks, x, y, z)) == 0
                && material.equals(material(volume, hooks, x, y, z));
    }

    private static int index(IntBounds3 bounds, int x, int y, int z) {
        final int localX = x - bounds.minX();
        final int localY = y - bounds.minY();
        final int localZ = z - bounds.minZ();
        return (localY * bounds.sizeZ() + localZ) * bounds.sizeX() + localX;
    }

    private static VoxelColliderData summarise(List<CollisionBox> boxes, List<CustomCell> customCells,
                                               double scale) {
        if (boxes.isEmpty() && customCells.isEmpty()) {
            return new VoxelColliderData(List.of(), List.of(), scale, 0.0,
                    new Vector3d(), new Matrix3d().zero(), new Vector3d());
        }

        double totalMass = 0.0;
        final Vector3d weightedCenter = new Vector3d();
        for (CollisionBox entry : boxes) {
            final double mass = entry.box.mass();
            totalMass += mass;
            weightedCenter.add(new Vector3d(entry.massCenter).mul(mass));
        }
        for (CustomCell cell : customCells) {
            totalMass += cell.mass;
            weightedCenter.add(new Vector3d(cell.massCenter()).mul(cell.mass));
        }

        final Vector3d centerOfMass = totalMass > 0.0
                ? weightedCenter.div(totalMass)
                : new Vector3d();
        final Matrix3d inertia = new Matrix3d().zero();
        final List<VoxelCellPart> customParts = new ArrayList<>();

        for (CollisionBox entry : boxes) {
            final VoxelBox box = entry.box;
            addBoxInertia(inertia, box.mass(),
                    entry.massCenter, box.sizeX(), box.sizeY(), box.sizeZ(),
                    centerOfMass, scale);
        }
        for (CustomCell cell : customCells) {
            if (cell.parts.isEmpty()) {
                continue;
            }
            customParts.addAll(cell.parts);
            double partVolume = 0.0;
            for (VoxelCellPart part : cell.parts) {
                partVolume += part.volume();
            }
            for (VoxelCellPart part : cell.parts) {
                final double partMass = partVolume > 0.0
                        ? cell.mass * part.volume() / partVolume
                        : cell.mass / cell.parts.size();
                addBoxInertia(inertia, partMass, part.center(),
                        part.sizeX(), part.sizeY(), part.sizeZ(),
                        centerOfMass, scale);
            }
        }

        final List<VoxelBox> plainBoxes = new ArrayList<>(boxes.size());
        for (CollisionBox entry : boxes) {
            plainBoxes.add(entry.box);
        }
        final Vector3d size = boundsSize(boxes, customParts, scale);
        return new VoxelColliderData(plainBoxes, customParts, scale, totalMass,
                centerOfMass, inertia, size);
    }

    private static void addBoxInertia(Matrix3d inertia, double mass, Vector3dc center,
                                      double sizeX, double sizeY, double sizeZ,
                                      Vector3dc centerOfMass, double scale) {
        final Vector3d r = new Vector3d(center).sub(centerOfMass).mul(scale);
        final double sx = sizeX * scale;
        final double sy = sizeY * scale;
        final double sz = sizeZ * scale;

        final double ixx = mass / 12.0 * (sy * sy + sz * sz);
        final double iyy = mass / 12.0 * (sx * sx + sz * sz);
        final double izz = mass / 12.0 * (sx * sx + sy * sy);

        inertia.m00 += ixx + mass * (r.y * r.y + r.z * r.z);
        inertia.m11 += iyy + mass * (r.x * r.x + r.z * r.z);
        inertia.m22 += izz + mass * (r.x * r.x + r.y * r.y);
        final double ixy = -mass * r.x * r.y;
        final double ixz = -mass * r.x * r.z;
        final double iyz = -mass * r.y * r.z;
        inertia.m01 += ixy;
        inertia.m10 += ixy;
        inertia.m02 += ixz;
        inertia.m20 += ixz;
        inertia.m12 += iyz;
        inertia.m21 += iyz;
    }

    private static Vector3d boundsSize(List<CollisionBox> boxes, List<VoxelCellPart> parts,
                                       double scale) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (CollisionBox entry : boxes) {
            final VoxelBox box = entry.box;
            minX = Math.min(minX, box.minX());
            minY = Math.min(minY, box.minY());
            minZ = Math.min(minZ, box.minZ());
            maxX = Math.max(maxX, box.minX() + box.sizeX());
            maxY = Math.max(maxY, box.minY() + box.sizeY());
            maxZ = Math.max(maxZ, box.minZ() + box.sizeZ());
        }
        for (VoxelCellPart part : parts) {
            minX = Math.min(minX, part.minX());
            minY = Math.min(minY, part.minY());
            minZ = Math.min(minZ, part.minZ());
            maxX = Math.max(maxX, part.minX() + part.sizeX());
            maxY = Math.max(maxY, part.minY() + part.sizeY());
            maxZ = Math.max(maxZ, part.minZ() + part.sizeZ());
        }
        if (!Double.isFinite(minX)) {
            return new Vector3d();
        }
        return new Vector3d((maxX - minX) * scale, (maxY - minY) * scale, (maxZ - minZ) * scale);
    }

    private record CollisionBox(VoxelBox box, Vector3d massCenter) {
    }

    private record CustomCell(int x, int y, int z, double mass,
                              List<VoxelCellPart> parts, Vector3dc centerOfMass) {
        Vector3d massCenter() {
            if (centerOfMass != null) {
                return new Vector3d(x + centerOfMass.x(), y + centerOfMass.y(), z + centerOfMass.z());
            }
            if (parts.isEmpty()) {
                return new Vector3d(x + 0.5, y + 0.5, z + 0.5);
            }
            double volume = 0.0;
            final Vector3d weighted = new Vector3d();
            for (VoxelCellPart part : parts) {
                final double partVolume = part.volume();
                volume += partVolume;
                weighted.add(new Vector3d(part.center()).mul(partVolume));
            }
            return volume > 0.0 ? weighted.div(volume) : new Vector3d(x + 0.5, y + 0.5, z + 0.5);
        }
    }
    /**
     * Builds a collider for a structure clipped by a portal plane. Each merged
     * box is clipped to a convex hull; mass and centre of mass are distributed
     * by volume over the kept pieces.
     */
    public static VoxelColliderData buildClipped(VoxelVolume volume, VoxelColliderOptions options,
                                                 VoxelColliderHooks hooks, StructureCut cut) {
        if (cut == null) {
            return buildCached(volume, options, hooks);
        }
        final VoxelColliderOptions opts = options == null ? VoxelColliderOptions.DEFAULT : options;
        final double scale = opts.blockScale();
        final VoxelColliderData source = build(volume, opts, hooks == null ? VoxelColliderHooks.NONE : hooks);
        final List<VoxelColliderData.ConvexPiece> pieces = new ArrayList<>();
        final List<VoxelCellPart> approxParts = new ArrayList<>();
        final List<double[]> pieceMassInfo = new ArrayList<>();
        double totalMass = 0.0;
        final Vector3d weighted = new Vector3d();

        for (VoxelBox box : source.boxes()) {
            final Vector3d center = box.center();
            final Vector3d half = new Vector3d(box.sizeX() * 0.5, box.sizeY() * 0.5, box.sizeZ() * 0.5);
            clipBox(box.mass(), center, half, cut, scale, pieces, approxParts, pieceMassInfo, weighted);
        }
        // Custom parts have no individual mass in the legacy collider; split the
        // remaining mass by volume so the total mass is preserved.
        double customVolume = 0.0;
        for (VoxelCellPart part : source.customParts()) {
            customVolume += part.volume();
        }
        final double customMass = Math.max(0.0, source.mass()
                - source.boxes().stream().mapToDouble(VoxelBox::mass).sum());
        for (VoxelCellPart part : source.customParts()) {
            final double mass = customVolume > 0.0 ? customMass * part.volume() / customVolume : 0.0;
            final Vector3d center = new Vector3d(part.minX() + part.sizeX() * 0.5,
                    part.minY() + part.sizeY() * 0.5, part.minZ() + part.sizeZ() * 0.5);
            clipBox(mass, center, new Vector3d(part.sizeX() * 0.5, part.sizeY() * 0.5, part.sizeZ() * 0.5),
                    cut, scale, pieces, approxParts, pieceMassInfo, weighted);
        }
        // Recompute total mass/COM from produced pieces (weighted above only
        // accumulated kept mass after clipping; use pieces list directly).
        totalMass = pieces.stream().mapToDouble(VoxelColliderData.ConvexPiece::mass).sum();
        weighted.zero();
        for (VoxelColliderData.ConvexPiece piece : pieces) {
            weighted.fma(piece.mass(), piece.centroid());
        }
        if (totalMass <= 0.0) {
            return new VoxelColliderData(List.of(), List.of(), List.of(), scale, 0.0,
                    new Vector3d(), new Matrix3d().zero(), new Vector3d());
        }
        final Vector3d com = weighted.div(totalMass);
        final Matrix3d inertia = new Matrix3d().zero();
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (VoxelColliderData.ConvexPiece piece : pieces) {
            final Aabb b = piece.shape().localBounds();
            final Vector3d off = new Vector3d(piece.centroid()).sub(com).mul(scale);
            final Vector3d half = b.halfExtents();
            final double sx = half.x() * 2.0 * scale, sy = half.y() * 2.0 * scale, sz = half.z() * 2.0 * scale;
            final double r2x = off.x(), r2y = off.y(), r2z = off.z();
            addMassInertia(inertia, piece.mass(), r2x, r2y, r2z, sx, sy, sz);
            minX = Math.min(minX, piece.centroid().x() - half.x());
            minY = Math.min(minY, piece.centroid().y() - half.y());
            minZ = Math.min(minZ, piece.centroid().z() - half.z());
            maxX = Math.max(maxX, piece.centroid().x() + half.x());
            maxY = Math.max(maxY, piece.centroid().y() + half.y());
            maxZ = Math.max(maxZ, piece.centroid().z() + half.z());
        }
        final Vector3d size = new Vector3d(maxX - minX, maxY - minY, maxZ - minZ);
        return new VoxelColliderData(List.of(), approxParts, pieces, scale, totalMass,
                com, inertia, size);
    }

    private static void clipBox(double mass, Vector3d center, Vector3d half, StructureCut cut,
                                double scale, List<VoxelColliderData.ConvexPiece> pieces,
                                List<VoxelCellPart> approxParts, List<double[]> massInfo,
                                Vector3d weighted) {
        final Vector3d corners = new Vector3d();
        boolean anyKept = false;
        boolean anyRejected = false;
        final double eps = 1.0e-7;
        for (int i = 0; i < 8; i++) {
            corners.set(center.x + ((i & 1) == 0 ? -half.x : half.x),
                    center.y + ((i & 2) == 0 ? -half.y : half.y),
                    center.z + ((i & 4) == 0 ? -half.z : half.z));
            final double d = cut.signedDistance(corners);
            final boolean kept = cut.keepPositive() ? d >= -eps : d <= eps;
            if (kept) anyKept = true; else anyRejected = true;
        }
        if (!anyKept) return;
        if (!anyRejected) {
            addPiece(mass, new BoxShape(new Vector3d(half).mul(scale)), new Vector3d(center),
                    center, half, cut, scale, pieces, approxParts, weighted);
            return;
        }
        final BoxShape box = new BoxShape(new Vector3d(half));
        final ShapeSplitter.Split split = ShapeSplitter.split(box,
                new Vector3d(cut.origin()).sub(center), cut.normal());
        final ShapeSplitter.Piece piece = cut.keepPositive() ? split.positive : split.negative;
        if (piece == null || piece.volume <= 1.0e-9) return;
        final double boxVolume = 8.0 * half.x * half.y * half.z;
        final double pieceMass = boxVolume > 0.0 ? mass * piece.volume / boxVolume : 0.0;
        PhysicsShape shape = piece.shape;
        if (shape instanceof ConvexHullShape hull) {
            final List<Vector3d> pts = new ArrayList<>();
            for (Vector3d v : hull.points()) pts.add(new Vector3d(v).mul(scale));
            shape = new ConvexHullShape(pts);
        } else {
            // Keep the shape if it is already in the right unit; box fallback.
            shape = new BoxShape(new Vector3d(1e-4));
        }
        final Vector3d centroid = new Vector3d(center).add(piece.centroid);
        pieces.add(new VoxelColliderData.ConvexPiece(shape, centroid, pieceMass));
        weighted.fma(pieceMass, centroid);
        final Aabb local = shape.localBounds();
        final Vector3d halfM = local.halfExtents();
        approxParts.add(new VoxelCellPart(
                centroid.x() - halfM.x() / scale, centroid.y() - halfM.y() / scale,
                centroid.z() - halfM.z() / scale,
                Math.max(1e-4, halfM.x() * 2.0 / scale),
                Math.max(1e-4, halfM.y() * 2.0 / scale),
                Math.max(1e-4, halfM.z() * 2.0 / scale)));
    }

    private static void addPiece(double mass, PhysicsShape shape, Vector3d centroid,
                                 Vector3d center, Vector3d half, StructureCut cut, double scale,
                                 List<VoxelColliderData.ConvexPiece> pieces,
                                 List<VoxelCellPart> approxParts, Vector3d weighted) {
        pieces.add(new VoxelColliderData.ConvexPiece(shape, centroid, mass));
        weighted.fma(mass, centroid);
        approxParts.add(new VoxelCellPart(center.x() - half.x, center.y() - half.y,
                center.z() - half.z, Math.max(1e-4, half.x * 2), Math.max(1e-4, half.y * 2),
                Math.max(1e-4, half.z * 2)));
    }

    private static void addMassInertia(Matrix3d inertia, double mass,
                                       double rx, double ry, double rz,
                                       double sx, double sy, double sz) {
        final double ixx = mass / 12.0 * (sy * sy + sz * sz);
        final double iyy = mass / 12.0 * (sx * sx + sz * sz);
        final double izz = mass / 12.0 * (sx * sx + sy * sy);
        inertia.m00 += ixx + mass * (ry * ry + rz * rz);
        inertia.m11 += iyy + mass * (rx * rx + rz * rz);
        inertia.m22 += izz + mass * (rx * rx + ry * ry);
        final double ixy = -mass * rx * ry;
        final double ixz = -mass * rx * rz;
        final double iyz = -mass * ry * rz;
        inertia.m01 += ixy; inertia.m10 += ixy;
        inertia.m02 += ixz; inertia.m20 += ixz;
        inertia.m12 += iyz; inertia.m21 += iyz;
    }

}
