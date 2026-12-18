package io.mikaple.crythst.api.physics.boundary;

import io.mikaple.crythst.api.world.RegionBounds;
import io.mikaple.crythst.math.Aabb;
import io.mikaple.crythst.physics.body.BodyHandle;
import io.mikaple.crythst.physics.query.BodyFilter;
import org.joml.Vector3d;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable definition of one {@link RegionBoundary}.
 *
 * <p>Bounds may be block-inclusive {@link RegionBounds} (the same WN-ES form
 * used by world regions) or a world-space {@link Aabb}. A region without a Y
 * range only constrains X/Z; bodies remain free to move above and below it.</p>
 *
 * <p>Prefer {@link Builder#body(BodyHandle)} or
 * {@link Builder#bodies(Collection)} for large worlds: those ids are indexed
 * by the constraint controller. A filter-only definition still works but tests
 * the filter for every world body.</p>
 */
public final class RegionBoundaryDef {
    private final Aabb bounds;
    private final boolean hasVerticalBounds;
    private final BodyFilter filter;
    private final Set<Long> bodyIds;
    private final boolean includeKinematic;
    private final double skin;
    private final boolean stopVelocity;

    private RegionBoundaryDef(Builder builder) {
        this.bounds = builder.bounds;
        this.hasVerticalBounds = builder.hasVerticalBounds;
        this.filter = builder.filter;
        this.bodyIds = Set.copyOf(builder.bodyIds);
        this.includeKinematic = builder.includeKinematic;
        this.skin = builder.skin;
        this.stopVelocity = builder.stopVelocity;
    }

    public static Builder builder(RegionBounds region) {
        Objects.requireNonNull(region, "region");
        final double minY = region.hasYRange() ? region.minY() : -Double.MAX_VALUE;
        final double maxY = region.hasYRange()
                ? (double) region.maxY() + 1.0 : Double.MAX_VALUE;
        return new Builder(new Aabb(
                new Vector3d(region.west(), minY, region.north()),
                new Vector3d((double) region.east() + 1.0, maxY,
                        (double) region.south() + 1.0)),
                region.hasYRange());
    }

    public static Builder builder(Aabb bounds) {
        return new Builder(Objects.requireNonNull(bounds, "bounds"), true);
    }

    public static Builder builder(Aabb bounds, boolean hasVerticalBounds) {
        return new Builder(Objects.requireNonNull(bounds, "bounds"), hasVerticalBounds);
    }

    public Aabb bounds() {
        return bounds;
    }

    public boolean hasVerticalBounds() {
        return hasVerticalBounds;
    }

    public BodyFilter filter() {
        return filter;
    }

    /**
     * Explicitly indexed body ids. When non-empty, the constraint controller
     * only tests this boundary for these bodies instead of scanning every
     * boundary for every body.
     */
    public Set<Long> bodyIds() {
        return bodyIds;
    }

    public boolean includeKinematic() {
        return includeKinematic;
    }

    public double skin() {
        return Math.max(0.0, skin);
    }

    public boolean stopVelocity() {
        return stopVelocity;
    }

    public static final class Builder {
        private final Aabb bounds;
        private final boolean hasVerticalBounds;
        private BodyFilter filter = BodyFilter.ALL;
        private final Set<Long> bodyIds = new LinkedHashSet<>();
        private boolean includeKinematic = true;
        private double skin = 1.0e-4;
        private boolean stopVelocity = true;

        private Builder(Aabb bounds, boolean hasVerticalBounds) {
            this.bounds = bounds;
            this.hasVerticalBounds = hasVerticalBounds;
        }

        /**
         * Restricts this constraint to one body. The id is matched, so a
         * replacement body object with the same id remains constrained.
         */
        public Builder body(BodyHandle body) {
            Objects.requireNonNull(body, "body");
            bodyIds.add(body.id());
            return this;
        }

        /** Adds several explicitly indexed bodies. */
        public Builder bodies(Collection<? extends BodyHandle> bodies) {
            Objects.requireNonNull(bodies, "bodies");
            for (BodyHandle body : bodies) {
                if (body != null) {
                    bodyIds.add(body.id());
                }
            }
            return this;
        }

        public Builder filter(BodyFilter filter) {
            this.filter = Objects.requireNonNull(filter, "filter");
            return this;
        }

        public Builder includeKinematic(boolean includeKinematic) {
            this.includeKinematic = includeKinematic;
            return this;
        }

        /**
         * Inset from each region plane. This keeps the body surface slightly
         * inside the boundary instead of exactly on it.
         */
        public Builder skin(double skin) {
            if (!Double.isFinite(skin) || skin < 0.0) {
                throw new IllegalArgumentException("skin must be finite and non-negative: " + skin);
            }
            this.skin = skin;
            return this;
        }

        public Builder stopVelocity(boolean stopVelocity) {
            this.stopVelocity = stopVelocity;
            return this;
        }

        public RegionBoundaryDef build() {
            return new RegionBoundaryDef(this);
        }
    }
}
