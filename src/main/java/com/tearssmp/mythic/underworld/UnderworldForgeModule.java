package com.tearssmp.mythic.underworld;

import com.tearssmp.mythic.TearsMythicPlugin;
import com.tearssmp.mythic.core.MythicItemRegistry;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.BubbleColumn;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class UnderworldForgeModule implements Listener {

    private static final String MODE_STAB = "STAB";
    private static final String MODE_NUKE = "NUKE";

    private static final int SLOT_CLAIM_ROD = 11;
    private static final int SLOT_RELOAD_STAB = 13;
    private static final int SLOT_RELOAD_NUKE = 15;
    private static final int SLOT_INFO = 22;

    private final TearsMythicPlugin plugin;
    private final MythicItemRegistry registry;
    private final NamespacedKey forgeUidKey;
    private final NamespacedKey stasisOwnerKey;
    private final NamespacedKey rodModeKey;
    private final NamespacedKey rodStabKey;
    private final NamespacedKey rodNukeKey;
    private final File stateFile;

    private World underworld;
    private boolean starterBuilt = false;
    private boolean forgeCompassActive = false;
    private String activeForgeCompassUid = "";
    private long reviveCooldownExpiryMs = 0L;
    private long oscReloadCooldownExpiryMs = 0L;

    private final Set<UUID> internalTeleporting = ConcurrentHashMap.newKeySet();
    private final Set<UUID> awaitingReviveInput = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> portalCooldownMs = new ConcurrentHashMap<>();
    private final Map<UUID, Long> chamberWarnMs = new ConcurrentHashMap<>();
    private final Map<UUID, TargetLock> orbitalLocks = new ConcurrentHashMap<>();
    // Trapped soul pearls left in the Underworld Stasis Chamber (UUID -> Player Name)
    private final Map<UUID, String> trappedSouls = new ConcurrentHashMap<>();
    private final Set<UUID> escapingNow = ConcurrentHashMap.newKeySet();
    private int stasisBobTick = 0;

    private BukkitTask ambientTask;

    public UnderworldForgeModule(TearsMythicPlugin plugin, MythicItemRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
        this.forgeUidKey = new NamespacedKey(plugin, "forge_compass_uid");
        this.stasisOwnerKey = new NamespacedKey(plugin, "uw_stasis_soul_owner");
        this.rodModeKey = new NamespacedKey(plugin, "osc_mode");
        this.rodStabKey = new NamespacedKey(plugin, "osc_stab_charges");
        this.rodNukeKey = new NamespacedKey(plugin, "osc_nuke_charges");
        this.stateFile = new File(plugin.getDataFolder(), "underworld_state.yml");
    }

    public World getUnderworld() { return underworld; }

    public void enable() {
        loadState();
        if (!plugin.getConfig().getBoolean("underworld.enabled", true)) {
            return;
        }
        initUnderworldWorld();
        ambientTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAmbient, 10L, 5L);
    }

    public void reload() {
        if (underworld != null) {
            applyUnderworldGameRules(underworld);
        }
    }

    public void disable() {
        if (ambientTask != null) {
            ambientTask.cancel();
            ambientTask = null;
        }
        orbitalLocks.clear();
        awaitingReviveInput.clear();
        escapingNow.clear();
        saveState();
    }

    public void resetCooldowns() {
        this.reviveCooldownExpiryMs = 0L;
        this.oscReloadCooldownExpiryMs = 0L;
        saveState();
    }

    public long getRemainingReviveSeconds() {
        long rem = reviveCooldownExpiryMs - System.currentTimeMillis();
        return rem > 0L ? (long) Math.ceil(rem / 1000.0) : 0L;
    }

    public long getRemainingOscReloadSeconds() {
        long rem = oscReloadCooldownExpiryMs - System.currentTimeMillis();
        return rem > 0L ? (long) Math.ceil(rem / 1000.0) : 0L;
    }

    private void initUnderworldWorld() {
        String name = plugin.getConfig().getString("underworld.world-name", "world_underworld");
        World existing = Bukkit.getWorld(name);
        if (existing != null) {
            this.underworld = existing;
        } else {
            WorldCreator creator = new WorldCreator(name);
            creator.environment(World.Environment.NETHER);
            creator.generator(new UnderworldChunkGenerator());
            creator.generateStructures(false);
            this.underworld = creator.createWorld();
        }
        if (this.underworld != null) {
            applyUnderworldGameRules(this.underworld);
            ensureSanctuaryIntact();
        }
    }

    /**
     * Verifies that the Underworld Arrival Courtyard floor and Forge Anchor physically exist.
     * Rebuilds the sanctuary automatically if chunks were reset, wiped, or never generated.
     */
    public void ensureSanctuaryIntact() {
        if (underworld == null) return;
        Location sp = getUnderworldSpawnLocation();
        Location fg = getForgeAnchorLocation();
        if (sp == null || fg == null) return;

        sp.getChunk().load(true);
        fg.getChunk().load(true);

        Location esc = getEscapeShrineLocation();
        if (esc != null) esc.getChunk().load(true);

        boolean floorSolid = underworld.getBlockAt(sp.getBlockX(), sp.getBlockY() - 1, sp.getBlockZ()).getType().isSolid();
        boolean anvilExists = isAnvil(underworld.getBlockAt(fg.getBlockX(), fg.getBlockY(), fg.getBlockZ()).getType());
        boolean stasisExists = esc == null || underworld.getBlockAt(esc.getBlockX(), esc.getBlockY() - 6, esc.getBlockZ()).getType() == Material.SOUL_SAND;

        if (!starterBuilt || !floorSolid || !anvilExists || !stasisExists) {
            buildStarterSanctuary();
            starterBuilt = true;
            saveState();
        }
        underworld.setSpawnLocation(sp.getBlockX(), sp.getBlockY(), sp.getBlockZ());
    }

    @SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
    private void applyUnderworldGameRules(World world) {
        if (world == null) return;
        boolean hideCoords = plugin.getConfig().getBoolean("underworld.hide-coordinates", true);
        try {
            for (GameRule<?> rule : GameRule.values()) {
                if (rule.getType() != Boolean.class) continue;
                String normalized = rule.getName().replace("_", "").toLowerCase(Locale.ROOT);
                try {
                    if (normalized.equals("reduceddebuginfo")) {
                        world.setGameRule((GameRule) rule, hideCoords);
                    } else if (normalized.equals("domobgriefing") || normalized.equals("mobgriefing")
                            || normalized.equals("dofiretick")) {
                        world.setGameRule((GameRule) rule, false);
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Could not apply some Underworld gamerules: " + e.getMessage());
        }
    }

    /**
     * Builds the complete Underworld Sanctuary Map:
     * 1) Vaulted Sealed Obsidian Forge Temple (radius 15, inside the 18-block compass-only seal)
     *    - Tiered Obsidian / Gilded Blackstone / Netherite floor sigil with under-floor lava channels
     *    - 8 curved obsidian ribs forming a dark temple dome with open sky oculus
     *    - Central elevated Revive Anchor dais (0, 66, 0) & Orbital Strike Cannon Core (0, 66, -6)
     * 2) Soul-Brazier Abyssal Causeway spanning the void from Arrival Fortress to the Sealed Gate
     * 3) Outer Arrival Ruins & Ornate Pearl Stasis Escape Shrine (outside the sealed chamber)
     */
    public void buildStarterSanctuary() {
        if (underworld == null) return;

        int fx = plugin.getConfig().getInt("underworld.forge-anchor.x", 0);
        int fy = plugin.getConfig().getInt("underworld.forge-anchor.y", 66);
        int fz = plugin.getConfig().getInt("underworld.forge-anchor.z", 0);

        int sx = (int) Math.floor(plugin.getConfig().getDouble("underworld.spawn.x", 0.5));
        int sy = (int) Math.floor(plugin.getConfig().getDouble("underworld.spawn.y", 66.0));
        int sz = (int) Math.floor(plugin.getConfig().getDouble("underworld.spawn.z", 42.5));

        int ex = plugin.getConfig().getInt("underworld.escape-shrine.x", 0);
        int ey = plugin.getConfig().getInt("underworld.escape-shrine.y", 66);
        int ez = plugin.getConfig().getInt("underworld.escape-shrine.z", 50);

        int cx = plugin.getConfig().getInt("underworld.cannon-core.x", 0);
        int cy = plugin.getConfig().getInt("underworld.cannon-core.y", 66);
        int cz = plugin.getConfig().getInt("underworld.cannon-core.z", -6);

        // ------------------------------------------------------------------
        // 1. SEALED FORGE TEMPLE (Circular Vaulted Obsidian Dome, Radius 15)
        // ------------------------------------------------------------------
        for (int dx = -15; dx <= 15; dx++) {
            for (int dz = -15; dz <= 15; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist <= 15.2) {
                    // Bedrock foundation under everything
                    underworld.getBlockAt(fx + dx, fy - 3, fz + dz).setType(Material.BEDROCK, false);

                    boolean isCrossAxis = (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) && dist <= 12.5;
                    boolean isRim = dist >= 13.6;
                    boolean isLavaChannel = (Math.abs(dx) == 4 || Math.abs(dz) == 4) && dist <= 11.5 && !isCrossAxis;

                    if (isLavaChannel) {
                        underworld.getBlockAt(fx + dx, fy - 2, fz + dz).setType(Material.MAGMA_BLOCK, false);
                        underworld.getBlockAt(fx + dx, fy - 1, fz + dz).setType(Material.TINTED_GLASS, false);
                    } else {
                        underworld.getBlockAt(fx + dx, fy - 2, fz + dz).setType(Material.OBSIDIAN, false);
                        Material floor;
                        if (isRim) {
                            floor = ((dx + dz) % 2 == 0) ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN;
                        } else if (isCrossAxis) {
                            floor = (dx == 0 || dz == 0) ? Material.GILDED_BLACKSTONE : Material.POLISHED_BLACKSTONE_BRICKS;
                        } else {
                            floor = ((dx + dz) % 2 == 0) ? Material.POLISHED_BLACKSTONE_BRICKS : Material.DEEPSLATE_TILES;
                        }
                        underworld.getBlockAt(fx + dx, fy - 1, fz + dz).setType(floor, false);
                    }

                    // Clear interior volume up to vault roof
                    for (int dy = 0; dy <= 16; dy++) {
                        underworld.getBlockAt(fx + dx, fy + dy, fz + dz).setType(Material.AIR, false);
                    }

                    // Perimeter Ruined Temple Wall (leaving entrance gap facing +Z toward the bridge)
                    if (dist >= 13.8 && dist <= 15.0 && !(dz > 11 && Math.abs(dx) <= 3)) {
                        int wallH = ((dx * dz) % 3 == 0) ? 7 : 5;
                        for (int dy = 0; dy < wallH; dy++) {
                            Material wm = (dy == 0 || dy == wallH - 1) ? Material.OBSIDIAN
                                    : (dy == 2 && (dx + dz) % 4 == 0 ? Material.CRYING_OBSIDIAN : Material.POLISHED_BLACKSTONE_BRICKS);
                            underworld.getBlockAt(fx + dx, fy + dy, fz + dz).setType(wm, false);
                        }
                    }
                }
            }
        }

        // 8 Towering Ribbed Obsidian Pillars curving into an open-crown temple dome
        int[][] ribs = {
                {12, 0}, {-12, 0}, {0, -12},
                {9, 9}, {-9, 9}, {9, -9}, {-9, -9},
                {4, 13}, {-4, 13}
        };
        for (int[] r : ribs) {
            int rx = r[0], rz = r[1];
            for (int dy = 0; dy <= 12; dy++) {
                Material pm = (dy == 0 || dy == 6 || dy == 12) ? Material.GILDED_BLACKSTONE
                        : (dy % 3 == 0 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN);
                underworld.getBlockAt(fx + rx, fy + dy, fz + rz).setType(pm, false);
            }
            // Overhead curved rib beam reaching inward toward open sky oculus
            for (int step = 1; step <= 5; step++) {
                int bx = fx + (int) Math.round(rx * (1.0 - step * 0.12));
                int bz = fz + (int) Math.round(rz * (1.0 - step * 0.12));
                int by = fy + 12 + (step / 2);
                underworld.getBlockAt(bx, by, bz).setType(step == 5 ? Material.SHROOMLIGHT : Material.OBSIDIAN, false);
            }
        }

        // Grand Entrance Archway facing +Z (bridge approach)
        for (int dy = 0; dy <= 8; dy++) {
            underworld.getBlockAt(fx - 3, fy + dy, fz + 14).setType(dy % 2 == 0 ? Material.OBSIDIAN : Material.CRYING_OBSIDIAN, false);
            underworld.getBlockAt(fx + 3, fy + dy, fz + 14).setType(dy % 2 == 0 ? Material.OBSIDIAN : Material.CRYING_OBSIDIAN, false);
        }
        for (int dx = -3; dx <= 3; dx++) {
            underworld.getBlockAt(fx + dx, fy + 8, fz + 14).setType(Math.abs(dx) <= 1 ? Material.GILDED_BLACKSTONE : Material.OBSIDIAN, false);
            underworld.getBlockAt(fx + dx, fy + 9, fz + 14).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
        }
        underworld.getBlockAt(fx - 2, fy + 7, fz + 14).setType(Material.SOUL_LANTERN, false);
        underworld.getBlockAt(fx + 2, fy + 7, fz + 14).setType(Material.SOUL_LANTERN, false);

        // ------------------------------------------------------------------
        // 2. ABYSSAL CAUSEWAY BRIDGE (Soul-Fire Braziers over the Void)
        // ------------------------------------------------------------------
        int minZ = Math.min(fz + 14, sz - 7);
        int maxZ = Math.max(fz + 14, sz - 7);
        for (int z = minZ; z <= maxZ; z++) {
            for (int dx = -3; dx <= 3; dx++) {
                underworld.getBlockAt(fx + dx, fy - 2, z).setType(Material.BEDROCK, false);
                Material deck = (dx == 0) ? Material.GILDED_BLACKSTONE
                        : (Math.abs(dx) == 3 ? Material.OBSIDIAN : Material.POLISHED_BLACKSTONE_BRICKS);
                underworld.getBlockAt(fx + dx, fy - 1, z).setType(deck, false);
                for (int dy = 0; dy <= 6; dy++) {
                    underworld.getBlockAt(fx + dx, fy + dy, z).setType(Material.AIR, false);
                }
                // Continuous solid safety railings along both edges so players can never fall off
                if (Math.abs(dx) == 3) {
                    if (z % 5 == 0) {
                        underworld.getBlockAt(fx + dx, fy, z).setType(Material.OBSIDIAN, false);
                        underworld.getBlockAt(fx + dx, fy + 1, z).setType(Material.SOUL_SOIL, false);
                        underworld.getBlockAt(fx + dx, fy + 2, z).setType(Material.SOUL_FIRE, false);
                    } else {
                        underworld.getBlockAt(fx + dx, fy, z).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
                        underworld.getBlockAt(fx + dx, fy + 1, z).setType(Material.BLACKSTONE_WALL, false);
                    }
                }
            }
        }

        // ------------------------------------------------------------------
        // 3. OUTER ARRIVAL FORTRESS & PEARL STASIS ESCAPE SHRINE (Safe outside 18-block seal)
        // ------------------------------------------------------------------
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -7; dz <= 14; dz++) {
                boolean border = (Math.abs(dx) == 10 || dz == -7 || dz == 14);
                boolean walkway = (Math.abs(dx) <= 1 && dz >= -7 && dz <= 10);
                underworld.getBlockAt(sx + dx, sy - 2, sz + dz).setType(Material.BEDROCK, false);
                Material tile = border ? Material.OBSIDIAN
                        : (walkway ? Material.POLISHED_BLACKSTONE_BRICKS
                        : ((dx + dz) % 3 == 0 ? Material.CRACKED_DEEPSLATE_BRICKS : Material.DEEPSLATE_BRICKS));
                underworld.getBlockAt(sx + dx, sy - 1, sz + dz).setType(tile, false);
                for (int dy = 0; dy <= 9; dy++) {
                    underworld.getBlockAt(sx + dx, sy + dy, sz + dz).setType(Material.AIR, false);
                }
                if (border && !(dz == -7 && Math.abs(dx) <= 2)) {
                    underworld.getBlockAt(sx + dx, sy, sz + dz).setType(
                            ((dx + dz) % 2 == 0) ? Material.BLACKSTONE_WALL : Material.POLISHED_BLACKSTONE_BRICKS, false
                    );
                }
            }
        }
        // Four corner obsidian spires on the Arrival Courtyard
        for (int[] c : new int[][]{{-9, -6}, {9, -6}, {-9, 13}, {9, 13}}) {
            for (int dy = 0; dy <= 7; dy++) {
                underworld.getBlockAt(sx + c[0], sy + dy, sz + c[1]).setType(
                        dy == 7 ? Material.SOUL_LANTERN : (dy == 6 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN), false
                );
            }
        }

        // ------------------------------------------------------------------
        // 4. INTERACTIVE CORE BLOCKS (Revive Anchor, Orbital Cannon Core, Pearl Escape Shrine)
        // ------------------------------------------------------------------
        // Forge Revive Anvil pedestal (fx, fy, fz)
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                underworld.getBlockAt(fx + dx, fy - 1, fz + dz).setType(
                        (dx == 0 && dz == 0) ? Material.NETHERITE_BLOCK : Material.GILDED_BLACKSTONE, false
                );
            }
        }
        underworld.getBlockAt(fx, fy, fz).setType(Material.ANVIL, false);

        // Orbital Strike Cannon Reloader Core (cx, cy, cz)
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                underworld.getBlockAt(cx + dx, cy - 1, cz + dz).setType(
                        (dx == 0 && dz == 0) ? Material.NETHERITE_BLOCK : Material.IRON_BLOCK, false
                );
            }
        }
        underworld.getBlockAt(cx, cy, cz).setType(Material.LODESTONE, false);
        underworld.getBlockAt(cx, cy + 1, cz).setType(Material.BEACON, false);
        underworld.getBlockAt(cx - 1, cy, cz).setType(Material.LIGHTNING_ROD, false);
        underworld.getBlockAt(cx + 1, cy, cz).setType(Material.LIGHTNING_ROD, false);

        // Real Soul Sand Ender Pearl Stasis Chamber (ex, ey, ez)
        // Obsidian archway frame over the stasis well
        for (int dy = 0; dy <= 4; dy++) {
            underworld.getBlockAt(ex - 2, ey + dy, ez).setType(Material.OBSIDIAN, false);
            underworld.getBlockAt(ex + 2, ey + dy, ez).setType(Material.OBSIDIAN, false);
        }
        for (int dx = -2; dx <= 2; dx++) {
            underworld.getBlockAt(ex + dx, ey + 4, ez).setType(dx == 0 ? Material.SEA_LANTERN : Material.CRYING_OBSIDIAN, false);
        }

        // Sealed 5-block-deep Soul Sand Stasis Shaft directly beneath (ex, ey, ez)
        for (int y = ey - 7; y <= ey - 1; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    Material wall = (y == ey - 7) ? Material.BEDROCK
                            : (y == ey - 1 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN);
                    underworld.getBlockAt(ex + dx, y, ez + dz).setType(wall, false);
                }
            }
        }
        underworld.getBlockAt(ex, ey - 7, ez).setType(Material.BEDROCK, false);
        underworld.getBlockAt(ex, ey - 6, ez).setType(Material.SOUL_SAND, false);
        for (int y = ey - 5; y <= ey - 1; y++) {
            Block waterBlk = underworld.getBlockAt(ex, y, ez);
            waterBlk.setType(Material.BUBBLE_COLUMN, false);
            if (waterBlk.getBlockData() instanceof BubbleColumn bc) {
                bc.setDrag(false); // false = upward Soul Sand stasis bubble column
                waterBlk.setBlockData(bc, false);
            }
        }
        // Open Dark Oak Trapdoor on top of the Soul Sand bubble column (classic stasis chamber)
        Block trapdoorBlk = underworld.getBlockAt(ex, ey, ez);
        trapdoorBlk.setType(Material.DARK_OAK_TRAPDOOR, false);
        if (trapdoorBlk.getBlockData() instanceof TrapDoor td) {
            td.setOpen(true);
            trapdoorBlk.setBlockData(td, false);
        }
        underworld.setSpawnLocation(sx, sy, sz);
        underworld.save();
    }

    public void buildMassiveFarlandsPortal(Location center) {
        if (center == null || center.getWorld() == null) return;
        World w = center.getWorld();
        int bx = center.getBlockX();
        int by = center.getBlockY();
        int bz = center.getBlockZ();

        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                w.getBlockAt(bx + dx, by - 1, bz + dz).setType(
                        (Math.abs(dx) == 6 || Math.abs(dz) == 4) ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN, false
                );
                for (int dy = 0; dy <= 12; dy++) {
                    w.getBlockAt(bx + dx, by + dy, bz + dz).setType(Material.AIR, false);
                }
            }
        }

        for (int dy = 0; dy <= 12; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                boolean border = (Math.abs(dx) == 4 || dy == 12 || (dy >= 10 && Math.abs(dx) >= 3));
                if (border) {
                    Material m = ((dx + dy) % 3 == 0) ? Material.CRYING_OBSIDIAN
                            : ((dx + dy) % 5 == 0 ? Material.AMETHYST_BLOCK : Material.OBSIDIAN);
                    w.getBlockAt(bx + dx, by + dy, bz).setType(m, false);
                    if (Math.abs(dx) == 4 && dy <= 11) {
                        w.getBlockAt(bx + dx, by + dy, bz - 1).setType(Material.OBSIDIAN, false);
                        w.getBlockAt(bx + dx, by + dy, bz + 1).setType(Material.OBSIDIAN, false);
                    }
                }
            }
        }

        plugin.getConfig().set("underworld.farlands-portal.world", w.getName());
        plugin.getConfig().set("underworld.farlands-portal.x", bx);
        plugin.getConfig().set("underworld.farlands-portal.y", by + 2);
        plugin.getConfig().set("underworld.farlands-portal.z", bz);
        plugin.saveConfig();
    }

    public boolean isForgeCompassActive() {
        return forgeCompassActive;
    }

    public boolean isForgeCompass(ItemStack item) {
        return registry.identify(item) == MythicItemRegistry.MythicType.FORGE_COMPASS;
    }

    public boolean isAuthenticForgeCompass(ItemStack item) {
        if (!isForgeCompass(item) || !item.hasItemMeta()) return false;
        if (!forgeCompassActive || activeForgeCompassUid == null || activeForgeCompassUid.isBlank()) return false;
        String uid = item.getItemMeta().getPersistentDataContainer().get(forgeUidKey, PersistentDataType.STRING);
        return activeForgeCompassUid.equals(uid);
    }

    public boolean isOrbitalRod(ItemStack item) {
        return registry.identify(item) == MythicItemRegistry.MythicType.ORBITAL_ROD;
    }

    public boolean hasForgeCompass(Player p) {
        if (p == null) return false;
        for (ItemStack it : p.getInventory().getContents()) {
            if (isAuthenticForgeCompass(it)) return true;
        }
        return isAuthenticForgeCompass(p.getItemOnCursor());
    }

    public boolean hasUnderworldAuthority(Player p) {
        return p != null && (hasForgeCompass(p) || p.hasPermission("tearssmp.underworld.bypass"));
    }

    /**
     * Strictly issues AT MOST ONE Forge Compass server-wide (even blocking admins/OPs).
     * Returns null if a Forge Compass already exists anywhere on the server.
     */
    public ItemStack tryClaimUniqueForgeCompass() {
        if (forgeCompassActive) {
            return null;
        }
        String newUid = UUID.randomUUID().toString();
        ItemStack compass = new ItemStack(Material.COMPASS, 1);
        ItemMeta meta = compass.getItemMeta();
        if (meta == null) return null;

        String rawName = plugin.getConfig().getString("underworld.forge-compass.name", "<dark_purple><bold>Forge</bold></dark_purple>");
        meta.displayName(plugin.parse(rawName).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));

        List<String> loreRaw = plugin.getConfig().getStringList("underworld.forge-compass.lore");
        if (!loreRaw.isEmpty()) {
            meta.lore(loreRaw.stream()
                    .map(l -> plugin.parse(l).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
                    .toList());
        }
        if (plugin.getConfig().getBoolean("underworld.forge-compass.enchantment-glint", true)) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (meta instanceof CompassMeta cm) {
            cm.setLodestoneTracked(false);
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(registry.getForgeCompassKey(), PersistentDataType.BYTE, (byte) 1);
        pdc.set(forgeUidKey, PersistentDataType.STRING, newUid);
        compass.setItemMeta(meta);

        this.forgeCompassActive = true;
        this.activeForgeCompassUid = newUid;
        saveState();
        return compass;
    }

    /**
     * Anti-dupe enforcement: guarantees strictly 1 authentic Forge Compass can exist across all online players.
     * Any cloned/middle-clicked extra copy or forged UID is silently stripped.
     */
    private void enforceSingleForgeCompassAcrossServer() {
        if (!forgeCompassActive) return;
        boolean foundOriginal = false;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerInventory inv = p.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (!isForgeCompass(it)) continue;
                if (isAuthenticForgeCompass(it) && !foundOriginal) {
                    foundOriginal = true;
                    if (it.getAmount() > 1) it.setAmount(1);
                } else {
                    inv.setItem(i, null);
                }
            }
            ItemStack cursor = p.getItemOnCursor();
            if (isForgeCompass(cursor)) {
                if (isAuthenticForgeCompass(cursor) && !foundOriginal) {
                    foundOriginal = true;
                    if (cursor.getAmount() > 1) cursor.setAmount(1);
                } else {
                    p.setItemOnCursor(null);
                }
            }
        }
    }

    public ItemStack createOrbitalRod(int stabCharges, int nukeCharges) {
        ItemStack rod = new ItemStack(Material.FISHING_ROD, 1);
        updateOrbitalRodMeta(rod, MODE_STAB, stabCharges, nukeCharges);
        return rod;
    }

    public void updateOrbitalRodMeta(ItemStack rod, String mode, int stabCharges, int nukeCharges) {
        if (rod == null || rod.getType() != Material.FISHING_ROD) return;
        ItemMeta meta = rod.getItemMeta();
        if (meta == null) return;

        int maxStab = Math.max(1, plugin.getConfig().getInt("underworld.orbital-cannon.max-stab-charges", 1));
        int maxNuke = Math.max(1, plugin.getConfig().getInt("underworld.orbital-cannon.max-nuke-charges", 1));
        int s = Math.max(0, Math.min(maxStab, stabCharges));
        int n = Math.max(0, Math.min(maxNuke, nukeCharges));
        String safeMode = MODE_NUKE.equalsIgnoreCase(mode) ? MODE_NUKE : MODE_STAB;

        String rawName = plugin.getConfig().getString("underworld.orbital-cannon.rod-name", "<gradient:#FF1E1E:#FFB800><bold>Orbital Strike Rod</bold></gradient>");
        meta.displayName(plugin.parse(rawName).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        meta.setEnchantmentGlintOverride(true);
        meta.setUnbreakable(true);

        List<Component> lore = List.of(
                noItalic("<gray>Active Mode:</gray> " + (MODE_NUKE.equals(safeMode) ? "<red><bold>NUKE SHOT</bold></red>" : "<gold><bold>STAB SHOT</bold></gold>")),
                noItalic("<gray>Stab Charges:</gray> <white>" + s + "/" + maxStab + "</white> <dark_gray>|</dark_gray> <gray>Nuke Charges:</gray> <white>" + n + "/" + maxNuke + "</white>"),
                Component.empty(),
                noItalic("<gray>▸ Shift + Right-Click:</gray> <white>Switch Stab / Nuke Mode</white>"),
                noItalic("<gray>▸ Cast (Right-Click):</gray> <white>Lock Target (up to 200 blocks)</white>"),
                noItalic("<gray>▸ Reel In:</gray> <red>FIRE ORBITAL STRIKE</red>"),
                noItalic("<dark_gray>Reload free at the Underworld Forge Cannon Core (15m CD)</dark_gray>")
        );
        meta.lore(lore);

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(registry.getOrbitalRodKey(), PersistentDataType.BYTE, (byte) 1);
        pdc.set(rodModeKey, PersistentDataType.STRING, safeMode);
        pdc.set(rodStabKey, PersistentDataType.INTEGER, s);
        pdc.set(rodNukeKey, PersistentDataType.INTEGER, n);
        rod.setItemMeta(meta);
    }

    private String getRodMode(ItemStack rod) {
        if (!isOrbitalRod(rod)) return MODE_STAB;
        String m = rod.getItemMeta().getPersistentDataContainer().get(rodModeKey, PersistentDataType.STRING);
        return MODE_NUKE.equalsIgnoreCase(m) ? MODE_NUKE : MODE_STAB;
    }

    private int getRodCharges(ItemStack rod, boolean nuke) {
        if (!isOrbitalRod(rod)) return 0;
        Integer val = rod.getItemMeta().getPersistentDataContainer().get(nuke ? rodNukeKey : rodStabKey, PersistentDataType.INTEGER);
        return val != null ? val : 0;
    }

    private ItemStack findOrbitalRod(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (isOrbitalRod(inv.getItem(i))) return inv.getItem(i);
        }
        if (isOrbitalRod(inv.getItemInOffHand())) return inv.getItemInOffHand();
        return null;
    }

    private void tickAmbient() {
        if (!plugin.getConfig().getBoolean("underworld.enabled", true)) return;

        Location portalLoc = getFarlandsPortalLocation();
        Location forgeLoc = getForgeAnchorLocation();
        double portalRad = plugin.getConfig().getDouble("underworld.farlands-portal.radius", 4.5);

        if (portalLoc != null && portalLoc.getWorld() != null
                && portalLoc.getWorld().isChunkLoaded(portalLoc.getBlockX() >> 4, portalLoc.getBlockZ() >> 4)) {
            Particle.DustOptions vortex = new Particle.DustOptions(Color.fromRGB(145, 25, 255), 1.7f);
            portalLoc.getWorld().spawnParticle(Particle.DUST, portalLoc.clone().add(0, 1.5, 0), 16, 1.8, 3.2, 0.35, 0, vortex, true);
            portalLoc.getWorld().spawnParticle(Particle.REVERSE_PORTAL, portalLoc.clone().add(0, 1.5, 0), 14, 1.8, 3.0, 0.4, 0.05);
        }

        if (underworld != null && forgeLoc != null) {
            if (underworld.isChunkLoaded(forgeLoc.getBlockX() >> 4, forgeLoc.getBlockZ() >> 4)) {
                underworld.spawnParticle(Particle.SOUL_FIRE_FLAME, forgeLoc.clone().add(0.5, 1.2, 0.5), 4, 0.25, 0.3, 0.25, 0.01);
            }
            Location esc = getEscapeShrineLocation();
            if (esc != null && underworld.isChunkLoaded(esc.getBlockX() >> 4, esc.getBlockZ() >> 4)) {
                underworld.spawnParticle(Particle.BUBBLE_COLUMN_UP, esc.clone().add(0.5, -0.3, 0.5), 6, 0.18, 0.3, 0.18, 0.04);
                underworld.spawnParticle(Particle.PORTAL, esc.clone().add(0.5, 0.8, 0.5), 8, 0.25, 0.35, 0.25, 0.05);
                tickSoulSandStasisPearls(esc);
            }
        }

        enforceSingleForgeCompassAcrossServer();

        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            updatePlayerForgeCompassNeedle(p, forgeLoc, portalLoc);

            if (portalLoc != null && p.getWorld().equals(portalLoc.getWorld())) {
                if (p.getLocation().distanceSquared(portalLoc) <= portalRad * portalRad) {
                    Long cd = portalCooldownMs.get(p.getUniqueId());
                    if (cd == null || (now - cd) > 3500L) {
                        portalCooldownMs.put(p.getUniqueId(), now);
                        teleportToUnderworld(p);
                    }
                }
            }

            TargetLock lock = orbitalLocks.get(p.getUniqueId());
            if (lock != null) {
                if (now > lock.expiresAtMs || !p.getWorld().equals(lock.target.getWorld())) {
                    orbitalLocks.remove(p.getUniqueId());
                } else {
                    Particle.DustOptions red = new Particle.DustOptions(Color.fromRGB(255, 25, 25), 2.0f);
                    for (double dy = 0; dy <= 28.0; dy += 2.0) {
                        p.spawnParticle(Particle.DUST, lock.target.clone().add(0, dy, 0), 2, 0.15, 0.1, 0.15, 0, red, true);
                    }
                }
            }
        }
    }

    private void updatePlayerForgeCompassNeedle(Player p, Location forgeLoc, Location portalLoc) {
        Location dest = isInUnderworld(p.getWorld()) ? forgeLoc : portalLoc;
        if (dest == null || dest.getWorld() == null || !dest.getWorld().equals(p.getWorld())) return;

        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (isAuthenticForgeCompass(it) && it.getItemMeta() instanceof CompassMeta cm) {
                cm.setLodestone(dest);
                cm.setLodestoneTracked(false);
                it.setItemMeta(cm);
            }
        }
    }

    public boolean isInUnderworld(World w) {
        return underworld != null && w != null && w.getUID().equals(underworld.getUID());
    }

    public Location getFarlandsPortalLocation() {
        String wName = plugin.getConfig().getString("underworld.farlands-portal.world", "world");
        World w = Bukkit.getWorld(wName);
        if (w == null) return null;
        return new Location(w,
                plugin.getConfig().getDouble("underworld.farlands-portal.x", 27000.0) + 0.5,
                plugin.getConfig().getDouble("underworld.farlands-portal.y", 80.0),
                plugin.getConfig().getDouble("underworld.farlands-portal.z", 0.5));
    }

    public Location getUnderworldSpawnLocation() {
        if (underworld == null) return null;
        return new Location(underworld,
                plugin.getConfig().getDouble("underworld.spawn.x", 0.5),
                plugin.getConfig().getDouble("underworld.spawn.y", 66.0),
                plugin.getConfig().getDouble("underworld.spawn.z", 42.5), 180f, 0f);
    }

    public Location getForgeAnchorLocation() {
        if (underworld == null) return null;
        return new Location(underworld,
                plugin.getConfig().getInt("underworld.forge-anchor.x", 0),
                plugin.getConfig().getInt("underworld.forge-anchor.y", 66),
                plugin.getConfig().getInt("underworld.forge-anchor.z", 0));
    }

    public Location getCannonCoreLocation() {
        if (underworld == null) return null;
        return new Location(underworld,
                plugin.getConfig().getInt("underworld.cannon-core.x", 0),
                plugin.getConfig().getInt("underworld.cannon-core.y", 66),
                plugin.getConfig().getInt("underworld.cannon-core.z", -6));
    }

    public Location getEscapeShrineLocation() {
        if (underworld == null) return null;
        return new Location(underworld,
                plugin.getConfig().getInt("underworld.escape-shrine.x", 0),
                plugin.getConfig().getInt("underworld.escape-shrine.y", 66),
                plugin.getConfig().getInt("underworld.escape-shrine.z", 50));
    }

    public void teleportToUnderworld(Player p) {
        if (underworld == null) {
            initUnderworldWorld();
        }
        if (underworld == null) return;

        ensureSanctuaryIntact();
        Location dest = getUnderworldSpawnLocation();
        if (dest == null) return;

        // Force-load 3x3 chunks around destination so the client never drops through unloaded air
        int cx = dest.getBlockX() >> 4;
        int cz = dest.getBlockZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                underworld.getChunkAt(cx + dx, cz + dz).load(true);
            }
        }

        // Absolute failsafe: guarantee solid floor directly under spawn even if custom coords were set in mid-air
        int bx = dest.getBlockX();
        int by = dest.getBlockY();
        int bz = dest.getBlockZ();
        if (!underworld.getBlockAt(bx, by - 1, bz).getType().isSolid()) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    underworld.getBlockAt(bx + dx, by - 2, bz + dz).setType(Material.BEDROCK, false);
                    underworld.getBlockAt(bx + dx, by - 1, bz + dz).setType(Material.OBSIDIAN, false);
                    underworld.getBlockAt(bx + dx, by, bz + dz).setType(Material.AIR, false);
                    underworld.getBlockAt(bx + dx, by + 1, bz + dz).setType(Material.AIR, false);
                }
            }
        }

        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        Location safeDest = new Location(underworld, bx + 0.5, by + 0.1, bz + 0.5, 180f, 0f);
        internalTeleport(p, safeDest);
        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        // Brief Slow Falling while client receives Underworld chunks so lag spikes never drop them
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 60, 0, false, false, false));
        p.playSound(safeDest, Sound.BLOCK_PORTAL_TRAVEL, 0.8f, 0.65f);
        sendXaeroFairPlayHide(p);
    }

    private void teleportToOverworldSpawn(Player p) {
        String owName = plugin.getConfig().getString("underworld.overworld-name", "world");
        World ow = Bukkit.getWorld(owName);
        if (ow == null && !Bukkit.getWorlds().isEmpty()) ow = Bukkit.getWorlds().get(0);
        if (ow == null) return;
        Location spawn = ow.getSpawnLocation().clone().add(0.5, 0.2, 0.5);
        internalTeleport(p, spawn);
        p.playSound(spawn, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.9f);
    }

    private void internalTeleport(Player p, Location dest) {
        UUID id = p.getUniqueId();
        internalTeleporting.add(id);
        try {
            p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
        } finally {
            Bukkit.getScheduler().runTaskLater(plugin, () -> internalTeleporting.remove(id), 4L);
        }
    }

    private void sendXaeroFairPlayHide(Player p) {
        if (!plugin.getConfig().getBoolean("underworld.hide-coordinates", true)) return;
        p.sendMessage(Component.text("§f§a§i§r§x§a§e§r§o"));
    }


    private boolean isAnvil(Material m) {
        return m == Material.ANVIL || m == Material.CHIPPED_ANVIL || m == Material.DAMAGED_ANVIL;
    }

    private boolean isInsideEscapeShaft(Location loc, Location esc) {
        if (loc == null || esc == null || loc.getWorld() == null || !loc.getWorld().equals(esc.getWorld())) return false;
        double dx = Math.abs(loc.getX() - (esc.getBlockX() + 0.5));
        double dz = Math.abs(loc.getZ() - (esc.getBlockZ() + 0.5));
        double y = loc.getY();
        return dx <= 1.25 && dz <= 1.25 && y >= (esc.getBlockY() - 6.5) && y <= (esc.getBlockY() + 1.2);
    }

    private UUID getStasisPearlOwner(EnderPearl pearl) {
        if (pearl == null) return null;
        String raw = pearl.getPersistentDataContainer().get(stasisOwnerKey, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private void configureFloatingSoulPearl(EnderPearl pearl, UUID ownerId, String ownerName, Location esc) {
        Location rest = new Location(underworld, esc.getBlockX() + 0.5, esc.getBlockY() - 0.65, esc.getBlockZ() + 0.5);
        pearl.setGravity(false);
        pearl.setVelocity(new Vector(0, 0, 0));
        pearl.setInvulnerable(true);
        pearl.setPersistent(true);
        pearl.setSilent(true);
        pearl.customName(plugin.parse("<aqua>✦ " + ownerName + "'s Soul</aqua>"));
        pearl.setCustomNameVisible(true);
        pearl.getPersistentDataContainer().set(stasisOwnerKey, PersistentDataType.STRING, ownerId.toString());
        pearl.teleport(rest);
    }

    /**
     * Captures a player's thrown Ender Pearl inside the Underworld Soul Sand Stasis Chamber:
     * - Leaves the pearl visibly bobbing in the stasis chamber (their trapped soul)
     * - Saves their soul in underworld_state.yml so it survives restarts & chunk unloads
     * - Teleports the player cleanly back to Overworld Spawn
     * - Anyone who later flips the trapdoor pulls them right back into the Underworld!
     */
    private void depositSoulPearlAndEscape(Player shooter, EnderPearl thrownPearl, Location esc) {
        UUID sid = shooter.getUniqueId();
        if (!escapingNow.add(sid)) return;

        // Remove any previous duplicate soul pearl entity owned by the same player
        for (EnderPearl existing : underworld.getEntitiesByClass(EnderPearl.class)) {
            if (existing.isValid() && sid.equals(getStasisPearlOwner(existing))
                    && (thrownPearl == null || !existing.getUniqueId().equals(thrownPearl.getUniqueId()))) {
                existing.remove();
            }
        }

        EnderPearl soulPearl = thrownPearl;
        if (soulPearl == null || !soulPearl.isValid() || soulPearl.isDead()) {
            Location spawnLoc = new Location(underworld, esc.getBlockX() + 0.5, esc.getBlockY() - 0.65, esc.getBlockZ() + 0.5);
            soulPearl = underworld.spawn(spawnLoc, EnderPearl.class);
        }
        configureFloatingSoulPearl(soulPearl, sid, shooter.getName(), esc);

        trappedSouls.put(sid, shooter.getName());
        saveState();

        underworld.playSound(esc, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_AMBIENT, 1.0f, 1.2f);
        underworld.playSound(esc, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.9f, 1.35f);
        underworld.spawnParticle(Particle.SOUL, esc.clone().add(0.5, 0.2, 0.5), 20, 0.25, 0.35, 0.25, 0.04);

        shooter.sendMessage(plugin.msg("uw-escape-success"));

        // Brief 6-tick pause so they see their soul pearl lock into the bubbles, then warp to Spawn
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            escapingNow.remove(sid);
            if (shooter.isOnline() && isInUnderworld(shooter.getWorld())) {
                teleportToOverworldSpawn(shooter);
            }
        }, 6L);
    }

    private void tickSoulSandStasisPearls(Location esc) {
        stasisBobTick++;
        Set<UUID> visualPresent = new HashSet<>();

        int idx = 0;
        for (EnderPearl pearl : underworld.getEntitiesByClass(EnderPearl.class)) {
            if (!pearl.isValid() || pearl.isDead()) continue;

            UUID storedOwner = getStasisPearlOwner(pearl);
            if (storedOwner != null) {
                if (!trappedSouls.containsKey(storedOwner)) {
                    pearl.remove();
                    continue;
                }
                visualPresent.add(storedOwner);
                // Smooth floating bob inside the Soul Sand bubble column without colliding with walls
                double bob = Math.sin((stasisBobTick * 0.45) + (idx * 1.1)) * 0.14;
                double offsetX = (trappedSouls.size() > 1) ? Math.cos(idx * 2.1) * 0.15 : 0.0;
                double offsetZ = (trappedSouls.size() > 1) ? Math.sin(idx * 2.1) * 0.15 : 0.0;
                pearl.setGravity(false);
                pearl.setVelocity(new Vector(0, 0, 0));
                pearl.teleport(new Location(underworld, esc.getBlockX() + 0.5 + offsetX, esc.getBlockY() - 0.65 + bob, esc.getBlockZ() + 0.5 + offsetZ));
                if (stasisBobTick % 3 == 0) {
                    underworld.spawnParticle(Particle.SOUL_FIRE_FLAME, pearl.getLocation(), 1, 0.08, 0.08, 0.08, 0.01);
                }
                idx++;
                continue;
            }

            // Freshly thrown player Ender Pearl entering the Soul Sand stasis shaft -> lock soul & escape!
            if (isInsideEscapeShaft(pearl.getLocation(), esc)
                    && pearl.getShooter() instanceof Player shooter
                    && shooter.isOnline()
                    && !escapingNow.contains(shooter.getUniqueId())) {
                depositSoulPearlAndEscape(shooter, pearl, esc);
            }
        }

        // Respawn missing visual soul pearls (e.g., after server restart or entity cleanup)
        if (!trappedSouls.isEmpty() && stasisBobTick % 10 == 0) {
            for (Map.Entry<UUID, String> entry : trappedSouls.entrySet()) {
                if (!visualPresent.contains(entry.getKey())) {
                    Location spawnLoc = new Location(underworld, esc.getBlockX() + 0.5, esc.getBlockY() - 0.65, esc.getBlockZ() + 0.5);
                    EnderPearl restored = underworld.spawn(spawnLoc, EnderPearl.class);
                    configureFloatingSoulPearl(restored, entry.getKey(), entry.getValue(), esc);
                }
            }
        }
    }

    /**
     * Triggered when ANYONE flips the Escape Stasis Trapdoor shut:
     * pulls all currently online trapped soul owners right back into the Underworld!
     */
    private void triggerTrapdoorPull(Player puller, Block trapdoorBlock, Location esc) {
        if (trappedSouls.isEmpty()) {
            puller.sendActionBar(plugin.rawMsg("uw-stasis-empty"));
            puller.playSound(puller.getLocation(), Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, 0.8f, 0.8f);
            return;
        }

        // Visually snap the trapdoor shut, then pop it back open after 1.5s
        if (trapdoorBlock.getBlockData() instanceof TrapDoor td) {
            td.setOpen(false);
            trapdoorBlock.setBlockData(td, false);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (trapdoorBlock.getBlockData() instanceof TrapDoor reopen) {
                    reopen.setOpen(true);
                    trapdoorBlock.setBlockData(reopen, false);
                }
            }, 30L);
        }
        underworld.playSound(esc, Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, 1.0f, 0.9f);

        List<String> pulledNames = new ArrayList<>();
        List<String> offlineNames = new ArrayList<>();

        // Safe pull destination right beside the Stasis Chamber on the Arrival Courtyard
        Location pullDest = new Location(underworld, esc.getBlockX() + 0.5, esc.getBlockY() + 0.1, esc.getBlockZ() - 2.0, 180f, 0f);
        if (!underworld.getBlockAt(pullDest.getBlockX(), pullDest.getBlockY() - 1, pullDest.getBlockZ()).getType().isSolid()) {
            pullDest = getUnderworldSpawnLocation();
        }

        for (Map.Entry<UUID, String> entry : new ArrayList<>(trappedSouls.entrySet())) {
            UUID targetId = entry.getKey();
            Player victim = Bukkit.getPlayer(targetId);
            if (victim == null || !victim.isOnline()) {
                offlineNames.add(entry.getValue());
                continue;
            }
            if (victim.getUniqueId().equals(puller.getUniqueId()) && isInUnderworld(victim.getWorld())) {
                continue;
            }

            // Consume their trapped soul pearl & drag them back into the Underworld!
            trappedSouls.remove(targetId);
            for (EnderPearl pearl : underworld.getEntitiesByClass(EnderPearl.class)) {
                if (pearl.isValid() && targetId.equals(getStasisPearlOwner(pearl))) {
                    pearl.remove();
                }
            }

            victim.setFallDistance(0f);
            victim.setVelocity(new Vector(0, 0, 0));
            internalTeleport(victim, pullDest);
            victim.setFallDistance(0f);
            victim.setVelocity(new Vector(0, 0, 0));
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 40, 0, false, false, false));
            sendXaeroFairPlayHide(victim);

            String vMsg = plugin.getConfig().getString(
                    "messages.uw-stasis-pulled-victim",
                    "<dark_purple><bold>SOUL PULLED!</bold></dark_purple> <red><white>{puller}</white> flipped the Underworld stasis trapdoor and dragged you back!</red>"
            ).replace("{puller}", puller.getName());
            victim.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + vMsg));
            victim.playSound(victim.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.7f);
            victim.playSound(victim.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 0.8f);

            pulledNames.add(victim.getName());
        }

        if (!pulledNames.isEmpty()) {
            saveState();
            underworld.spawnParticle(Particle.REVERSE_PORTAL, esc.clone().add(0.5, 0.8, 0.5), 40, 0.6, 0.8, 0.6, 0.12);
            underworld.playSound(esc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.75f);
            String pMsg = plugin.getConfig().getString(
                    "messages.uw-stasis-pulled-puller",
                    "<dark_purple><bold>STASIS TRIGGERED!</bold></dark_purple> <green>Pulled <white>{players}</white> back into the Underworld!</green>"
            ).replace("{players}", String.join(", ", pulledNames));
            puller.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + pMsg));
        } else if (!offlineNames.isEmpty()) {
            puller.sendActionBar(plugin.parse("<gray>Trapped soul(s) are offline: <white>" + String.join(", ", offlineNames) + "</white></gray>"));
        } else {
            puller.sendActionBar(plugin.rawMsg("uw-stasis-empty"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStasisPearlHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof EnderPearl pearl)) return;
        if (!isInUnderworld(pearl.getWorld())) return;

        // Never let a stored soul pearl trigger a vanilla hit
        if (getStasisPearlOwner(pearl) != null) {
            e.setCancelled(true);
            return;
        }

        Location esc = getEscapeShrineLocation();
        if (esc == null) return;
        if (!isInsideEscapeShaft(pearl.getLocation(), esc)
                && (e.getHitBlock() == null || !isInsideEscapeShaft(e.getHitBlock().getLocation().add(0.5, 0.5, 0.5), esc))) {
            return;
        }

        // Capture the thrown pearl inside the Soul Sand stasis shaft instead of vanilla hit damage
        e.setCancelled(true);
        if (pearl.getShooter() instanceof Player shooter && shooter.isOnline()) {
            depositSoulPearlAndEscape(shooter, pearl, esc);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStasisWaterPhysics(BlockPhysicsEvent e) {
        if (!isInUnderworld(e.getBlock().getWorld())) return;
        Material t = e.getBlock().getType();
        if (t != Material.BUBBLE_COLUMN && t != Material.WATER) return;
        Location esc = getEscapeShrineLocation();
        if (esc != null && isInsideEscapeShaft(e.getBlock().getLocation().add(0.5, 0.5, 0.5), esc)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isInUnderworld(e.getBlock().getWorld()) && !hasUnderworldAuthority(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(plugin.rawMsg("uw-build-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isInUnderworld(e.getBlock().getWorld()) && !hasUnderworldAuthority(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(plugin.rawMsg("uw-build-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (isInUnderworld(e.getBlock().getWorld()) && !hasUnderworldAuthority(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(plugin.rawMsg("uw-build-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (isInUnderworld(e.getBlock().getWorld()) && !hasUnderworldAuthority(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(plugin.rawMsg("uw-build-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (isInUnderworld(e.getLocation().getWorld())) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (isInUnderworld(e.getBlock().getWorld())) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortalCreateInUnderworld(PortalCreateEvent e) {
        if (isInUnderworld(e.getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMobSpawn(CreatureSpawnEvent e) {
        if (!isInUnderworld(e.getLocation().getWorld())) return;
        if (e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM || e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.COMMAND) return;
        boolean allowEndermen = plugin.getConfig().getBoolean("underworld.allow-endermen", true);
        if (!allowEndermen || e.getEntityType() != EntityType.ENDERMAN) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMoveSealedChamber(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (!isInUnderworld(p.getWorld())) return;
        if (!plugin.getConfig().getBoolean("underworld.seal-chamber-to-compass-only", true)) return;
        if (hasUnderworldAuthority(p)) return;

        Location to = e.getTo();
        Location forge = getForgeAnchorLocation();
        if (to == null || forge == null) return;
        double rad = plugin.getConfig().getDouble("underworld.forge-chamber-radius", 18.0);
        double distSq = Math.pow(to.getX() - (forge.getX() + 0.5), 2) + Math.pow(to.getZ() - (forge.getZ() + 0.5), 2);
        if (distSq < rad * rad) {
            // Safely block entry without ever launching players sideways off the bridge into the void
            Location from = e.getFrom();
            double fromDistSq = Math.pow(from.getX() - (forge.getX() + 0.5), 2) + Math.pow(from.getZ() - (forge.getZ() + 0.5), 2);
            if (fromDistSq >= rad * rad) {
                Location back = from.clone();
                back.setYaw(to.getYaw());
                back.setPitch(to.getPitch());
                e.setTo(back);
                p.setVelocity(new Vector(0, 0, 0));
            } else {
                // If somehow deep inside without the compass, safely warp them back to the Arrival Courtyard
                Location safeSpawn = getUnderworldSpawnLocation();
                if (safeSpawn != null) {
                    p.setFallDistance(0f);
                    p.setVelocity(new Vector(0, 0, 0));
                    internalTeleport(p, safeSpawn);
                }
            }

            long now = System.currentTimeMillis();
            Long prev = chamberWarnMs.get(p.getUniqueId());
            if (prev == null || (now - prev) > 1200L) {
                chamberWarnMs.put(p.getUniqueId(), now);
                p.sendActionBar(plugin.rawMsg("uw-chamber-sealed"));
                p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.9f, 0.7f);
                p.spawnParticle(Particle.DUST, p.getLocation().add(0, 1, 0), 16, 0.5, 0.8, 0.5, 0,
                        new Particle.DustOptions(Color.fromRGB(140, 0, 220), 1.5f), true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onUnderworldCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!isInUnderworld(p.getWorld()) || p.hasPermission("tearssmp.underworld.bypass")) return;
        String msg = e.getMessage().trim();
        if (!msg.startsWith("/")) return;
        String cmd = msg.substring(1).split("\s+")[0].toLowerCase(Locale.ROOT);
        int colon = cmd.indexOf(':');
        if (colon >= 0) cmd = cmd.substring(colon + 1);

        Set<String> blocked = new HashSet<>();
        for (String c : plugin.getConfig().getStringList("underworld.blocked-commands")) {
            blocked.add(c.toLowerCase(Locale.ROOT));
        }
        if (blocked.contains(cmd)) {
            e.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("uw-command-blocked"));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.7f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onUnderworldTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (internalTeleporting.contains(p.getUniqueId()) || p.hasPermission("tearssmp.underworld.bypass")) return;

        World fromW = e.getFrom().getWorld();
        World toW = (e.getTo() != null) ? e.getTo().getWorld() : null;
        boolean fromUw = isInUnderworld(fromW);
        boolean toUw = isInUnderworld(toW);

        if ((fromUw || toUw)
                && (e.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND || e.getCause() == PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            e.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("uw-command-blocked"));
            return;
        }

        if (toUw && !hasUnderworldAuthority(p)
                && plugin.getConfig().getBoolean("underworld.seal-chamber-to-compass-only", true)) {
            Location forge = getForgeAnchorLocation();
            if (forge != null && e.getTo() != null) {
                double rad = plugin.getConfig().getDouble("underworld.forge-chamber-radius", 18.0);
                double distSq = Math.pow(e.getTo().getX() - (forge.getX() + 0.5), 2) + Math.pow(e.getTo().getZ() - (forge.getZ() + 0.5), 2);
                if (distSq < rad * rad) {
                    e.setCancelled(true);
                    p.sendActionBar(plugin.rawMsg("uw-chamber-sealed"));
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNetherPortalExit(PlayerPortalEvent e) {
        Player p = e.getPlayer();
        if (isInUnderworld(e.getFrom().getWorld())) {
            e.setCancelled(true);
            return;
        }
        int limit = plugin.getConfig().getInt("underworld.block-nether-shortcut-past", 15000);
        if (limit <= 0 || hasUnderworldAuthority(p)) return;

        if (e.getFrom().getWorld().getEnvironment() == World.Environment.NETHER
                && e.getTo() != null && e.getTo().getWorld() != null
                && e.getTo().getWorld().getEnvironment() == World.Environment.NORMAL) {
            if (Math.abs(e.getTo().getX()) >= limit || Math.abs(e.getTo().getZ()) >= limit) {
                e.setCancelled(true);
                p.sendMessage(plugin.msg("uw-nether-shortcut-blocked"));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.65f);
            }
        }
    }

    @EventHandler
    public void onWorldChanged(PlayerChangedWorldEvent e) {
        if (isInUnderworld(e.getPlayer().getWorld())) {
            sendXaeroFairPlayHide(e.getPlayer());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (isInUnderworld(e.getPlayer().getWorld())) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (e.getPlayer().isOnline()) sendXaeroFairPlayHide(e.getPlayer());
            }, 15L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        awaitingReviveInput.remove(id);
        orbitalLocks.remove(id);
        portalCooldownMs.remove(id);
        chamberWarnMs.remove(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action act = e.getAction();
        Player p = e.getPlayer();

        ItemStack hand = e.getItem();
        if ((act == Action.RIGHT_CLICK_AIR || act == Action.RIGHT_CLICK_BLOCK) && isOrbitalRod(hand) && p.isSneaking()) {
            e.setCancelled(true);
            String curMode = getRodMode(hand);
            String nextMode = MODE_STAB.equals(curMode) ? MODE_NUKE : MODE_STAB;
            int stab = getRodCharges(hand, false);
            int nuke = getRodCharges(hand, true);
            updateOrbitalRodMeta(hand, nextMode, stab, nuke);
            orbitalLocks.remove(p.getUniqueId());
            p.sendActionBar(plugin.parse("<yellow>Orbital Mode:</yellow> "
                    + (MODE_NUKE.equals(nextMode) ? "<red><bold>NUKE SHOT</bold></red> <gray>(" + nuke + " loaded)</gray>"
                    : "<gold><bold>STAB SHOT</bold></gold> <gray>(" + stab + " loaded)</gray>")));
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.9f, 1.35f);
            return;
        }

        if (act != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        if (!isInUnderworld(b.getWorld())) return;

        Location esc = getEscapeShrineLocation();
        if (esc != null && sameBlock(b.getLocation(), esc)) {
            e.setCancelled(true);
            e.setUseInteractedBlock(Event.Result.DENY);
            e.setUseItemInHand(Event.Result.DENY);

            ItemStack main = p.getInventory().getItemInMainHand();
            if (main.getType() == Material.ENDER_PEARL && !p.isSneaking()) {
                // Player clicked trapdoor with an Ender Pearl -> deposit their soul pearl cleanly & warp to Spawn
                main.setAmount(main.getAmount() - 1);
                depositSoulPearlAndEscape(p, null, esc);
                return;
            }

            // Flipping the trapdoor (empty hand / any item / Shift+Right-Click) pulls all online trapped souls back!
            if (!trappedSouls.isEmpty()) {
                triggerTrapdoorPull(p, b, esc);
            } else {
                p.sendActionBar(plugin.rawMsg("uw-escape-need-pearl"));
                p.playSound(p.getLocation(), Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, 0.7f, 0.8f);
            }
            return;
        }

        Location forge = getForgeAnchorLocation();
        if (forge != null && sameBlock(b.getLocation(), forge)) {
            e.setCancelled(true);
            e.setUseInteractedBlock(Event.Result.DENY);
            e.setUseItemInHand(Event.Result.DENY);
            if (!hasUnderworldAuthority(p)) {
                p.sendActionBar(plugin.rawMsg("uw-chamber-sealed"));
                return;
            }
            long rem = getRemainingReviveSeconds();
            if (rem > 0L) {
                p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.forge-revive-cooldown", "")
                        .replace("{time}", formatHms(rem))));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                return;
            }
            awaitingReviveInput.add(p.getUniqueId());
            p.sendMessage(plugin.rawMsg("forge-revive-prompt"));
            p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.85f, 0.9f);
            return;
        }

        Location cannon = getCannonCoreLocation();
        if (cannon != null && (sameBlock(b.getLocation(), cannon) || sameBlock(b.getLocation(), cannon.clone().add(0, 1, 0)))) {
            e.setCancelled(true);
            e.setUseInteractedBlock(Event.Result.DENY);
            e.setUseItemInHand(Event.Result.DENY);
            if (!hasUnderworldAuthority(p)) {
                p.sendActionBar(plugin.rawMsg("uw-chamber-sealed"));
                return;
            }
            openOrbitalReloadGui(p);
            return;
        }

        if (b.getType() == Material.RESPAWN_ANCHOR) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onReviveNameChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!awaitingReviveInput.remove(p.getUniqueId())) return;
        e.setCancelled(true);
        String name = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            if (name.equalsIgnoreCase("cancel") || name.isBlank()) {
                p.sendActionBar(plugin.parse("<gray>Forge Revive cancelled.</gray>"));
                return;
            }
            if (!hasUnderworldAuthority(p)) {
                p.sendActionBar(plugin.rawMsg("uw-chamber-sealed"));
                return;
            }
            long rem = getRemainingReviveSeconds();
            if (rem > 0L) {
                p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.forge-revive-cooldown", "")
                        .replace("{time}", formatHms(rem))));
                return;
            }
            if (!name.matches("[A-Za-z0-9_]{2,16}") || Bukkit.getPlayerExact(name) != null) {
                p.sendMessage(plugin.parse(plugin.getConfig().getString("messages.forge-revive-not-eliminated", "")
                        .replace("{player}", name)));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                return;
            }

            String rawCmd = plugin.getConfig().getString("underworld.revive-anchor.lifestealz-revive-command", "revive %player%")
                    .replace("%player%", name);

            List<String> feedbackLines = new ArrayList<>();
            CommandSender captureSender = Bukkit.createCommandSender(comp ->
                    feedbackLines.add(PlainTextComponentSerializer.plainText().serialize(comp).toLowerCase(Locale.ROOT))
            );
            boolean dispatched = Bukkit.dispatchCommand(captureSender, rawCmd);

            String combined = String.join(" | ", feedbackLines);
            boolean failed = !dispatched
                    || combined.contains("not eliminated")
                    || combined.contains("not banned")
                    || combined.contains("not found")
                    || combined.contains("doesn't exist")
                    || combined.contains("does not exist")
                    || combined.contains("never joined")
                    || combined.contains("never played")
                    || combined.contains("cannot")
                    || combined.contains("already")
                    || combined.contains("invalid")
                    || combined.contains("unknown command")
                    || combined.contains("error");

            if (failed) {
                p.sendMessage(plugin.parse(plugin.getConfig().getString("messages.forge-revive-not-eliminated", "")
                        .replace("{player}", name)));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                return;
            }

            long cdSec = Math.max(60L, plugin.getConfig().getLong("underworld.revive-anchor.cooldown-seconds", 86400L));
            reviveCooldownExpiryMs = System.currentTimeMillis() + cdSec * 1000L;
            saveState();

            p.sendMessage(plugin.parse(plugin.getConfig().getString("messages.forge-revive-success", "")
                    .replace("{player}", name)));
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.1f);
            Location fl = getForgeAnchorLocation();
            if (fl != null && underworld != null) {
                underworld.spawnParticle(Particle.SOUL, fl.clone().add(0.5, 1.2, 0.5), 35, 0.6, 0.8, 0.6, 0.08);
            }
        });
    }

    public void openOrbitalReloadGui(Player p) {
        OrbitalGuiHolder holder = new OrbitalGuiHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, plugin.parse("<dark_red><bold>Orbital Cannon Core</bold></dark_red> <dark_gray>»</dark_gray> <gold>Reloader</gold>"));
        holder.setInventory(inv);

        ItemStack pane = guiItem(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);

        ItemStack rod = findOrbitalRod(p);
        int stab = rod != null ? getRodCharges(rod, false) : 0;
        int nuke = rod != null ? getRodCharges(rod, true) : 0;
        int maxStab = Math.max(1, plugin.getConfig().getInt("underworld.orbital-cannon.max-stab-charges", 1));
        int maxNuke = Math.max(1, plugin.getConfig().getInt("underworld.orbital-cannon.max-nuke-charges", 1));
        long cd = getRemainingOscReloadSeconds();

        inv.setItem(SLOT_CLAIM_ROD, guiItem(Material.FISHING_ROD, "<gold><bold>Claim Orbital Strike Rod</bold></gold>",
                rod != null
                        ? List.of("<green>You already carry an Orbital Strike Rod.</green>")
                        : List.of("<yellow>Click to claim a bound Orbital Strike Rod (Free).</yellow>")));

        inv.setItem(SLOT_RELOAD_STAB, guiItem(Material.LIGHTNING_ROD, "<gold><bold>Reload STAB SHOT</bold></gold>",
                List.of("<gray>Drills a deep vertical shaft straight down to bedrock.</gray>",
                        "<gray>Loaded:</gray> <white>" + stab + "/" + maxStab + "</white>",
                        cd > 0L ? "<red>Core Cooldown: " + formatHms(cd) + "</red>" : "<green>Click to Reload (Free | 15m CD)</green>")));

        inv.setItem(SLOT_RELOAD_NUKE, guiItem(Material.TNT, "<red><bold>Reload NUKE SHOT</bold></red>",
                List.of("<gray>Wemmbu-style concentric TNT rings from the sky.</gray>",
                        "<gray>Loaded:</gray> <white>" + nuke + "/" + maxNuke + "</white>",
                        cd > 0L ? "<red>Core Cooldown: " + formatHms(cd) + "</red>" : "<green>Click to Reload (Free | 15m CD)</green>")));

        inv.setItem(SLOT_INFO, guiItem(Material.BEACON, "<light_purple><bold>Cannon Status</bold></light_purple>",
                List.of("<gray>Reload Cooldown:</gray> " + (cd > 0L ? "<red>" + formatHms(cd) + "</red>" : "<green>READY</green>"),
                        "<dark_gray>Cast rod to lock target (200 blks) -> Reel in to FIRE.</dark_gray>")));

        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.2f);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOrbitalGuiClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof OrbitalGuiHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (!hasUnderworldAuthority(p)) { p.closeInventory(); return; }

        int raw = e.getRawSlot();
        if (raw == SLOT_CLAIM_ROD) {
            if (findOrbitalRod(p) != null) {
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f);
                return;
            }
            Map<Integer, ItemStack> ov = p.getInventory().addItem(createOrbitalRod(0, 0));
            ov.values().forEach(d -> p.getWorld().dropItemNaturally(p.getLocation(), d));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
            openOrbitalReloadGui(p);
            return;
        }

        if (raw != SLOT_RELOAD_STAB && raw != SLOT_RELOAD_NUKE) return;
        boolean nuke = (raw == SLOT_RELOAD_NUKE);

        ItemStack rod = findOrbitalRod(p);
        if (rod == null) {
            rod = createOrbitalRod(0, 0);
            Map<Integer, ItemStack> ov = p.getInventory().addItem(rod);
            ov.values().forEach(d -> p.getWorld().dropItemNaturally(p.getLocation(), d));
            rod = findOrbitalRod(p);
            if (rod == null) return;
        }

        long cd = getRemainingOscReloadSeconds();
        if (cd > 0L) {
            p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.osc-reload-cooldown", "")
                    .replace("{time}", formatHms(cd))));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
            return;
        }

        int maxStab = Math.max(1, plugin.getConfig().getInt("underworld.orbital-cannon.max-stab-charges", 1));
        int maxNuke = Math.max(1, plugin.getConfig().getInt("underworld.orbital-cannon.max-nuke-charges", 1));
        int stab = getRodCharges(rod, false);
        int nukeC = getRodCharges(rod, true);

        if (nuke && nukeC >= maxNuke) { p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f); return; }
        if (!nuke && stab >= maxStab) { p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f); return; }

        if (nuke) nukeC++; else stab++;
        updateOrbitalRodMeta(rod, nuke ? MODE_NUKE : MODE_STAB, stab, nukeC);

        long cdSec = Math.max(0L, plugin.getConfig().getLong("underworld.orbital-cannon.reload-cooldown-seconds", 900L));
        if (cdSec > 0L) {
            oscReloadCooldownExpiryMs = System.currentTimeMillis() + cdSec * 1000L;
            saveState();
        }

        p.closeInventory();
        p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.osc-reloaded", "")
                .replace("{mode}", nuke ? "NUKE SHOT" : "STAB SHOT")));
        p.playSound(p.getLocation(), Sound.BLOCK_PISTON_EXTEND, 1.0f, 0.7f);
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.4f);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOrbitalRodFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        ItemStack rod = p.getInventory().getItemInMainHand();
        if (!isOrbitalRod(rod)) rod = p.getInventory().getItemInOffHand();
        if (!isOrbitalRod(rod)) return;

        if (isInUnderworld(p.getWorld())) {
            e.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("osc-blocked-area"));
            return;
        }

        String mode = getRodMode(rod);
        boolean isNuke = MODE_NUKE.equals(mode);
        int charges = getRodCharges(rod, isNuke);

        if (e.getState() == PlayerFishEvent.State.FISHING) {
            if (charges <= 0) {
                e.setCancelled(true);
                p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.osc-no-ammo", "")
                        .replace("{mode}", isNuke ? "NUKE SHOT" : "STAB SHOT")));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                return;
            }

            double maxRange = plugin.getConfig().getDouble("underworld.orbital-cannon.aim-max-range-blocks", 200.0);
            RayTraceResult ray = p.getWorld().rayTraceBlocks(p.getEyeLocation(), p.getEyeLocation().getDirection(), maxRange, FluidCollisionMode.ALWAYS, false);
            Location target = (ray != null && ray.getHitPosition() != null)
                    ? ray.getHitPosition().toLocation(p.getWorld())
                    : p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(Math.min(80.0, maxRange)));
            target.setY(p.getWorld().getHighestBlockYAt(target) + 1.0);

            if (isInsideSpawnProtection(target)) {
                e.setCancelled(true);
                p.sendActionBar(plugin.rawMsg("osc-blocked-area"));
                return;
            }

            long timeoutMs = Math.max(3L, plugin.getConfig().getLong("underworld.orbital-cannon.lock-timeout-seconds", 10L)) * 1000L;
            orbitalLocks.put(p.getUniqueId(), new TargetLock(target, mode, System.currentTimeMillis() + timeoutMs));
            p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.osc-locked", "")
                    .replace("{mode}", isNuke ? "NUKE SHOT" : "STAB SHOT")
                    .replace("{x}", String.valueOf(target.getBlockX()))
                    .replace("{y}", String.valueOf(target.getBlockY()))
                    .replace("{z}", String.valueOf(target.getBlockZ()))));
            p.playSound(p.getLocation(), Sound.ITEM_LODESTONE_COMPASS_LOCK, 1.0f, 1.35f);
            return;
        }

        TargetLock lock = orbitalLocks.remove(p.getUniqueId());
        if (lock == null || System.currentTimeMillis() > lock.expiresAtMs) return;

        boolean fireNuke = MODE_NUKE.equals(lock.mode);
        int curStab = getRodCharges(rod, false);
        int curNuke = getRodCharges(rod, true);
        if ((fireNuke && curNuke <= 0) || (!fireNuke && curStab <= 0)) {
            p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.osc-no-ammo", "")
                    .replace("{mode}", fireNuke ? "NUKE SHOT" : "STAB SHOT")));
            return;
        }

        if (fireNuke) curNuke--; else curStab--;
        updateOrbitalRodMeta(rod, lock.mode, curStab, curNuke);

        double warnSec = Math.max(1.0, plugin.getConfig().getDouble("underworld.orbital-cannon.warning-seconds", 3.5));
        p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.osc-fired", "")
                .replace("{mode}", fireNuke ? "NUKE SHOT" : "STAB SHOT")
                .replace("{sec}", String.valueOf(warnSec))));

        executeOrbitalStrike(p, lock.target, fireNuke, warnSec);
    }

    private void executeOrbitalStrike(Player shooter, Location impact, boolean nuke, double warningSec) {
        World w = impact.getWorld();
        if (w == null) return;

        int warnTicks = (int) Math.round(warningSec * 20.0);
        w.playSound(impact, Sound.ENTITY_WARDEN_SONIC_CHARGE, 4.0f, 0.55f);
        w.playSound(impact, Sound.ENTITY_WITHER_SPAWN, 2.5f, 0.65f);

        final int[] tick = {0};
        final BukkitTask[] beamRef = new BukkitTask[1];
        beamRef[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (tick[0] >= warnTicks) {
                if (beamRef[0] != null) beamRef[0].cancel();
                if (nuke) fireNukePayload(shooter, impact);
                else fireStabPayload(shooter, impact);
                return;
            }
            Particle.DustOptions beamCol = new Particle.DustOptions(nuke ? Color.fromRGB(255, 30, 30) : Color.fromRGB(255, 190, 30), 2.5f);
            Particle.DustOptions coreCol = new Particle.DustOptions(Color.fromRGB(255, 255, 255), 1.8f);
            int topY = Math.min(w.getMaxHeight() - 1, impact.getBlockY() + 140);
            for (int y = impact.getBlockY(); y <= topY; y += 3) {
                w.spawnParticle(Particle.DUST, impact.getX(), y, impact.getZ(), 2, 0.35, 0.2, 0.35, 0, beamCol, true);
                if (y % 6 == 0) w.spawnParticle(Particle.DUST, impact.getX(), y, impact.getZ(), 1, 0.08, 0.1, 0.08, 0, coreCol, true);
            }
            if (tick[0] % 15 == 0) {
                w.playSound(impact, Sound.BLOCK_NOTE_BLOCK_BIT, 3.0f, 1.5f + (tick[0] / (float) warnTicks));
            }
            tick[0] += 3;
        }, 0L, 3L);
    }

    private void fireStabPayload(Player shooter, Location impact) {
        World w = impact.getWorld();
        if (w == null) return;
        int waves = Math.max(4, plugin.getConfig().getInt("underworld.orbital-cannon.stab.waves", 18));
        long interval = Math.max(1L, plugin.getConfig().getLong("underworld.orbital-cannon.stab.wave-interval-ticks", 2L));
        float yield = (float) plugin.getConfig().getDouble("underworld.orbital-cannon.stab.tnt-yield", 4.2);
        boolean clearLiquids = plugin.getConfig().getBoolean("underworld.orbital-cannon.stab.clear-liquids", true);

        w.playSound(impact, Sound.ENTITY_WARDEN_SONIC_BOOM, 4.0f, 0.7f);
        w.strikeLightningEffect(impact);

        for (int i = 0; i < waves; i++) {
            final int step = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!w.isChunkLoaded(impact.getBlockX() >> 4, impact.getBlockZ() >> 4)) return;
                int topY = w.getHighestBlockYAt(impact);
                int dropY = Math.max(w.getMinHeight() + 6, topY - (step * 3));

                if (clearLiquids) {
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            for (int dy = -2; dy <= 4; dy++) {
                                Block blk = w.getBlockAt(impact.getBlockX() + dx, Math.max(w.getMinHeight() + 2, dropY + dy), impact.getBlockZ() + dz);
                                if (blk.getType() == Material.WATER || blk.getType() == Material.LAVA) {
                                    blk.setType(Material.AIR, false);
                                }
                            }
                        }
                    }
                }

                Location spawn = new Location(w, impact.getX(), Math.min(w.getMaxHeight() - 4, dropY + 12.0), impact.getZ());
                TNTPrimed tnt = w.spawn(spawn, TNTPrimed.class);
                tnt.setSource(shooter);
                tnt.setFuseTicks(8);
                tnt.setYield(yield);
                tnt.setVelocity(new Vector(0, -2.4, 0));
            }, i * interval);
        }
    }

    private void fireNukePayload(Player shooter, Location impact) {
        World w = impact.getWorld();
        if (w == null) return;
        int rings = Math.max(2, Math.min(9, plugin.getConfig().getInt("underworld.orbital-cannon.nuke.rings", 6)));
        double spacing = plugin.getConfig().getDouble("underworld.orbital-cannon.nuke.ring-spacing-blocks", 4.5);
        int mult = Math.max(4, Math.min(12, plugin.getConfig().getInt("underworld.orbital-cannon.nuke.tnt-per-ring-multiplier", 8)));
        double dropH = plugin.getConfig().getDouble("underworld.orbital-cannon.nuke.drop-height-above-target", 68.0);
        long delay = Math.max(2L, plugin.getConfig().getLong("underworld.orbital-cannon.nuke.ring-delay-ticks", 4L));
        float yield = (float) plugin.getConfig().getDouble("underworld.orbital-cannon.nuke.tnt-yield", 5.5);

        w.playSound(impact, Sound.ENTITY_ENDER_DRAGON_DEATH, 3.0f, 0.55f);
        w.strikeLightningEffect(impact);

        double spawnY = Math.min(w.getMaxHeight() - 4, impact.getY() + dropH);
        spawnNukeTnt(w, shooter, impact.getX(), spawnY, impact.getZ(), yield, 42);

        for (int r = 1; r <= rings; r++) {
            final int ring = r;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!w.isChunkLoaded(impact.getBlockX() >> 4, impact.getBlockZ() >> 4)) return;
                double radius = ring * spacing;
                int count = ring * mult;
                for (int k = 0; k < count; k++) {
                    double angle = (2.0 * Math.PI * k) / count;
                    double tx = impact.getX() + Math.cos(angle) * radius;
                    double tz = impact.getZ() + Math.sin(angle) * radius;
                    spawnNukeTnt(w, shooter, tx, spawnY, tz, yield, 42 + ring);
                }
            }, ring * delay);
        }
    }

    private void spawnNukeTnt(World w, Player shooter, double x, double y, double z, float yield, int fuse) {
        TNTPrimed tnt = w.spawn(new Location(w, x, y, z), TNTPrimed.class);
        tnt.setSource(shooter);
        tnt.setFuseTicks(fuse);
        tnt.setYield(yield);
        tnt.setVelocity(new Vector(0, -1.35, 0));
    }

    private boolean isInsideSpawnProtection(Location loc) {
        if (loc == null || loc.getWorld() == null) return true;
        double rad = plugin.getConfig().getDouble("underworld.orbital-cannon.spawn-protection-radius", 120.0);
        if (rad <= 0.0) return false;
        Location sp = loc.getWorld().getSpawnLocation();
        double distSq = Math.pow(loc.getX() - sp.getX(), 2) + Math.pow(loc.getZ() - sp.getZ(), 2);
        return distSq <= rad * rad;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemDmg(EntityDamageEvent e) {
        if (e.getEntity() instanceof Item it && (isForgeCompass(it.getItemStack()) || isOrbitalRod(it.getItemStack()))
                && e.getCause() != EntityDamageEvent.DamageCause.VOID) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemCombust(EntityCombustEvent e) {
        if (e.getEntity() instanceof Item it && (isForgeCompass(it.getItemStack()) || isOrbitalRod(it.getItemStack()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForgeCompassDespawn(ItemDespawnEvent e) {
        if (isAuthenticForgeCompass(e.getEntity().getItemStack())) {
            forgeCompassActive = false;
            activeForgeCompassUid = "";
            saveState();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onForgeCompassVoidRemove(EntityRemoveEvent e) {
        if (!(e.getEntity() instanceof Item it) || !isAuthenticForgeCompass(it.getItemStack())) return;
        if (e.getCause() == EntityRemoveEvent.Cause.DESPAWN || e.getCause() == EntityRemoveEvent.Cause.OUT_OF_WORLD) {
            forgeCompassActive = false;
            activeForgeCompassUid = "";
            saveState();
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerVoidDeathForgeUnlock(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (p.getLocation().getY() >= p.getWorld().getMinHeight()) return;
        boolean lostInVoid = false;
        for (int i = e.getDrops().size() - 1; i >= 0; i--) {
            if (isAuthenticForgeCompass(e.getDrops().get(i))) {
                e.getDrops().remove(i);
                lostInVoid = true;
            }
        }
        if (lostInVoid) {
            forgeCompassActive = false;
            activeForgeCompassUid = "";
            saveState();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepEnch(PrepareItemEnchantEvent e) { if (isForgeCompass(e.getItem()) || isOrbitalRod(e.getItem())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEnch(EnchantItemEvent e) { if (isForgeCompass(e.getItem()) || isOrbitalRod(e.getItem())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGrind(PrepareGrindstoneEvent e) {
        GrindstoneInventory inv = e.getInventory();
        if (isForgeCompass(inv.getUpperItem()) || isForgeCompass(inv.getLowerItem())
                || isOrbitalRod(inv.getUpperItem()) || isOrbitalRod(inv.getLowerItem())) e.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSmith(PrepareSmithingEvent e) {
        for (ItemStack it : e.getInventory().getContents()) {
            if (isForgeCompass(it) || isOrbitalRod(it)) { e.setResult(null); return; }
        }
    }

    private boolean sameBlock(Location a, Location b) {
        return a != null && b != null && a.getWorld() != null && b.getWorld() != null
                && a.getWorld().equals(b.getWorld())
                && a.getBlockX() == b.getBlockX() && a.getBlockY() == b.getBlockY() && a.getBlockZ() == b.getBlockZ();
    }

    private ItemStack guiItem(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m, 1);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(name));
            if (!lore.isEmpty()) meta.lore(lore.stream().map(this::noItalic).toList());
            it.setItemMeta(meta);
        }
        return it;
    }

    private Component noItalic(String s) {
        return plugin.parse(s).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private String formatHms(long totalSec) {
        long s = Math.max(0L, totalSec);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long rem = s % 60L;
        if (h > 0L) return h + "h " + m + "m " + rem + "s";
        if (m > 0L) return m + "m " + rem + "s";
        return rem + "s";
    }

    private void loadState() {
        trappedSouls.clear();
        if (!stateFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(stateFile);
        starterBuilt = y.getBoolean("starter-built", false);
        forgeCompassActive = y.getBoolean("forge-compass-active", false);
        activeForgeCompassUid = y.getString("forge-compass-uid", "");
        reviveCooldownExpiryMs = Math.max(0L, y.getLong("revive-cd-expiry", 0L));
        oscReloadCooldownExpiryMs = Math.max(0L, y.getLong("osc-reload-cd-expiry", 0L));
        ConfigurationSection sec = y.getConfigurationSection("trapped-souls");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                try {
                    trappedSouls.put(UUID.fromString(k), sec.getString(k, "Unknown"));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private void saveState() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        YamlConfiguration y = new YamlConfiguration();
        y.set("starter-built", starterBuilt);
        y.set("forge-compass-active", forgeCompassActive);
        y.set("forge-compass-uid", activeForgeCompassUid != null ? activeForgeCompassUid : "");
        y.set("revive-cd-expiry", reviveCooldownExpiryMs);
        y.set("osc-reload-cd-expiry", oscReloadCooldownExpiryMs);
        for (Map.Entry<UUID, String> e : trappedSouls.entrySet()) {
            y.set("trapped-souls." + e.getKey(), e.getValue());
        }
        try { y.save(stateFile); } catch (IOException e) { plugin.getLogger().warning("Save underworld_state.yml error: " + e.getMessage()); }
    }

    private record TargetLock(Location target, String mode, long expiresAtMs) {}
}
