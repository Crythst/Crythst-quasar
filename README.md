# Crythst Quasar

**Crythst Quasar** is the physics, structure and portal library for **Minecraft / Fabric 26.4.1**. It builds on the [Crythst](https://github.com/Crythst/Crythst-lib) core library and provides:

- Bullet (`libbulletjme`) rigid bodies, constraints, queries, character controllers and fixed-step worlds;
- voxel structures, greedy colliders, mass/inertia data, arbitrary-direction gravity and interaction/sync;
- immersive rectangular/polygon portals with entity/player traversal, per-physics-step rigid-body portal traversal, portal-cut bodies and portal-continued raycasts;
- structure assembly, sublevels and structure rendering, plus physics instancing for core schematic volumes;
- optional Create-Fly compatibility.

- Mod id: `crythst_quasar`
- Java package: `io.mikaple.crythst`
- Entrypoints: `QuasarFabric`, `QuasarClient`
- Requires: `crythst`, Fabric API, Java 25

## Build

```bash
# Build Crythst core first (sibling checkout)
(cd ../Crythst && ./glasew jar)

# Build / test Quasar
./glasew build
./glasew test
./glasew runClient
./glasew runServer
```

The bundled `gradle/glasew/glasew` binary is used by `./glasew` and `./gradlew`; no external glasew installation is required. Quasar resolves the core jar from `../Crythst/build/libs/crythst-26.4.1-0.1.0.jar` by default, or use `-Pcrythst_jar=/absolute/path/to/crythst.jar`.

## Layout

- `physics/` — Bullet backend, bodies, shapes, constraints, queries, structures, voxels and portals;
- `integration/minecraft/` — server/client Minecraft integration, structure interaction/sync, terrain and buoyancy;
- `integration/fabric/` — Fabric entrypoints, networking and commands;
- `client/render/` — structure, portal and debug renderers;
- `api/` — public physics, structure, assembly, portal and render APIs (schematic physics instancing bridge);
- `mixin/` — physics/portal/structure mixins.

## License

MIT; see `LICENSE`. Third-party components are listed in `NOTICE` and `THIRD_PARTY_NOTICES.md`.
