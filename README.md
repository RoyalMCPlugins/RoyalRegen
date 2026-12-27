# RoyalRegen

Makes farms and mines that players can harvest, where the blocks come back after a while. You draw a zone and list its blocks; everything else in the zone is protected.

- Harvests count as normal breaks, so jobs, skills and quests see them.
- Own drops, required tools or levels, and ore mixes.
- Loot for brushing suspicious sand and gravel.
- Felling whole trees, and blocks that show a placeholder until they return.
- A title when a player discovers a zone.

## Requirements

Paper 26.2 or newer and Java 25. WorldGuard, PlaceholderAPI, EcoItems, RoyalSkyblock and MySQL are optional.

## Documentation

https://royalmcplugins.github.io/plugins/royalregen/

Setup, zones, drops, protection, commands and storage.

For developers: [events and lookups](https://royalmcplugins.github.io/plugins/royalregen/works-with#for-developers) and [all plugin APIs](https://royalmcplugins.github.io/developers/).

## Download

https://github.com/RoyalMCPlugins/RoyalRegen/releases

## Building

Needs JDK 25 and Maven.

```bash
mvn clean package
```

The jar is `target/RoyalRegen.jar`.

## License

MIT, see [LICENSE](LICENSE).
