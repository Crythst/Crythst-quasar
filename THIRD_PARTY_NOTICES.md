# Third-party notices

Crythst Quasar is released under the MIT License; see `LICENSE`.

## Bundled / runtime

### libbulletjme 23.2.0

- https://github.com/stephengold/Libbulletjme
- BSD 3-Clause (Java/JNI glue); Bullet Physics zlib; V-HACD BSD-style.
- JVM classes are nested in the jar; desktop and Android natives are unpacked
  into `native/` and loaded at runtime.
- Full license: https://github.com/stephengold/Libbulletjme/blob/master/LICENSE

## Build / runtime APIs (not bundled)

- **Fabric Loader / Fabric API / Fabric Loom** — Apache License 2.0.
- **Minecraft** — Mojang Studios / Microsoft; compile/runtime dependency, not
  distributed.
- **JOML** — MIT; provided by Minecraft at runtime.
- **Create-Fly** — `compileOnly` via JitPack; not in the runtime jar.

## Related project

- **Crythst** — https://github.com/Crythst/Crythst-lib; core runtime library
  dependency.
