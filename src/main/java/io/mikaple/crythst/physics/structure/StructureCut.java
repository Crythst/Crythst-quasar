package io.mikaple.crythst.physics.structure;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * A half-space clip applied to a structure's voxel grid.
 *
 * <p>The plane is expressed in structure-local <em>voxel</em> coordinates, the
 * same coordinates used by {@code VoxelVolume}. It is used when a portal
 * slices a structure: both pieces keep the original grid and pose, while one
 * piece keeps the positive side and the other keeps the negative side. The
 * collider and renderer clip block geometry against this plane and texture the
 * cut face with the block's side texture.</p>
 */
public record StructureCut(Vector3d origin, Vector3d normal, boolean keepPositive) {
    public StructureCut {
        if (origin == null || normal == null) {
            throw new IllegalArgumentException("cut origin and normal must not be null");
        }
        origin = new Vector3d(origin);
        normal = new Vector3d(normal);
        if (!finite(origin) || !finite(normal)
                || normal.lengthSquared() < 1.0e-18) {
            throw new IllegalArgumentException("cut plane must be finite with a non-zero normal");
        }
        normal.normalize();
    }

    public Vector3d origin() {
        return new Vector3d(origin);
    }

    public Vector3d normal() {
        return new Vector3d(normal);
    }

    public double signedDistance(Vector3dc voxelPoint) {
        return (voxelPoint.x() - origin.x) * normal.x
                + (voxelPoint.y() - origin.y) * normal.y
                + (voxelPoint.z() - origin.z) * normal.z;
    }

    public boolean keeps(double x, double y, double z) {
        final double d = (x - origin.x) * normal.x
                + (y - origin.y) * normal.y
                + (z - origin.z) * normal.z;
        return keepPositive ? d >= 0.0 : d <= 0.0;
    }

    public boolean keeps(Vector3dc point) {
        return keeps(point.x(), point.y(), point.z());
    }

    /**
     * True when the cutting plane passes through the interior of the unit
     * voxel cube. A plane lying exactly on a cell face does not cut that cell.
     */
    public boolean cutsCell(int x, int y, int z) {
        final double eps = 1.0e-7;
        boolean positive = false;
        boolean negative = false;
        for (int corner = 0; corner < 8; corner++) {
            final double cx = x + ((corner & 1) == 0 ? 0.0 : 1.0);
            final double cy = y + ((corner & 2) == 0 ? 0.0 : 1.0);
            final double cz = z + ((corner & 4) == 0 ? 0.0 : 1.0);
            final double d = (cx - origin.x) * normal.x
                    + (cy - origin.y) * normal.y
                    + (cz - origin.z) * normal.z;
            if (d > eps) {
                positive = true;
            }
            if (d < -eps) {
                negative = true;
            }
        }
        return positive && negative;
    }

    public StructureCut opposite() {
        return new StructureCut(origin, normal, !keepPositive);
    }

    private static boolean finite(Vector3dc v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
}
