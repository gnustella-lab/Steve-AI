# Publishing Steve AI Releases

This fork does not commit compiled JARs or other binary assets. Release artifacts are produced by GitHub Actions from source.

## Publish from a tag

```bash
git tag v1.10.1
git push origin v1.10.1
```

## Publish manually

Run the **Release compiled mod jar** workflow from GitHub Actions and provide a tag such as `v1.10.1`.

The workflow builds the project with Java 25 / Gradle 9.7.1 against Minecraft 26.3 for both loaders:

- Forge 66.1.9: `build/libs/steve-ai-mod-<version>.jar`
- NeoForge 26.3.0.119: `neoforge/build/libs/steve-ai-mod-neoforge-<version>.jar`

It verifies that each JAR contains every required runtime library, boots each loader's GameTest server, and uploads both installable JARs with their `.sha256` checksums to the GitHub Release. The Forge `-slim.jar` artifact is not published because it cannot run by itself.
