package com.tearssmp.mythic.hunter;

import com.tearssmp.mythic.TearsMythicPlugin;
import com.tearssmp.mythic.core.MythicItemRegistry;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class HunterCompassModule implements Listener {

    public static final int GUI_SIZE = 54;
    public static final int PAGE_SLOTS = 45;
    public static final int BTN_PREV = 45;
    public static final int BTN_INFO = 49;
    public static final int BTN_NEXT = 53;

    private final TearsMythicPlugin plugin;
    private final MythicItemRegistry registry;
    private final NamespacedKey uidKey;
    private final NamespacedKey heartKey;
    private final NamespacedKey guiTargetKey;
    private final NamespacedKey recipeKey;
    private final File stateFile;

    private final Map<UUID, HuntSession> byHunter = new ConcurrentHashMap<>();
    private final Map<UUID, HuntSession> byTarget = new ConcurrentHashMap<>();
    private final Set<UUID> combatLogKilling = ConcurrentHashMap.newKeySet();
    private final Map<UUID, DeathSnapshot> deathSnapshots = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastCompassClickTick = new ConcurrentHashMap<>();

    private final Map<UUID, Integer> disconnectStrikes = new ConcurrentHashMap<>();
    private final Set<UUID> pendingCompassRemovals = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> pendingHeartRewards = new ConcurrentHashMap<>();
    private final Map<UUID, PendingHeartDeduction> pendingHeartDeductions = new ConcurrentHashMap<>();

    private BukkitTask fastTask;
    private BukkitTask secondTask;

    public HunterCompassModule(TearsMythicPlugin plugin, MythicItemRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
        this.uidKey = new NamespacedKey(plugin, "hunter_compass_uid");
        this.heartKey = new NamespacedKey(plugin, "hunter_stolen_heart");
        this.guiTargetKey = new NamespacedKey(plugin, "hunter_gui_target");
        this.recipeKey = new NamespacedKey(plugin, "hunter_compass_recipe");
        this.stateFile = new File(plugin.getDataFolder(), "hunter_state.yml");
    }

    public void enable() {
        loadState();
        syncRecipe();
        fastTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickFast, 4L, 4L);
        secondTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickOneSecond, 20L, 20L);
    }

    public void reload() {
        syncRecipe();
    }

    public void disable() {
        if (fastTask != null) { fastTask.cancel(); fastTask = null; }
        if (secondTask != null) { secondTask.cancel(); secondTask = null; }
        for (HuntSession s : new ArrayList<>(byHunter.values())) cleanupBossBars(s);
        byHunter.clear();
        byTarget.clear();
        combatLogKilling.clear();
        deathSnapshots.clear();
        saveState();
        Bukkit.removeRecipe(recipeKey);
    }

    public boolean isHunterCompass(ItemStack item) {
        return registry.identify(item) == MythicItemRegistry.MythicType.HUNTER_COMPASS;
    }

    public boolean isStolenHeart(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(heartKey, PersistentDataType.BYTE);
    }

    public boolean isBeingHunted(UUID playerId) { return byTarget.containsKey(playerId); }

    public boolean isActivelyRestricted(UUID playerId) {
        HuntSession s = byTarget.get(playerId);
        return s != null && !s.pausedForDimension;
    }

    public Collection<HuntSession> getActiveSessions() { return byHunter.values(); }
    public int getDisconnectStrikes(UUID id) { return disconnectStrikes.getOrDefault(id, 0); }

    public void resetDisconnectStrikes(UUID id) {
        if (disconnectStrikes.remove(id) != null) saveState();
    }

    public ItemStack createHunterCompass() {
        ItemStack compass = new ItemStack(Material.COMPASS, 1);
        ItemMeta meta = compass.getItemMeta();
        if (meta == null) return compass;

        String rawName = plugin.getConfig().getString(
                "hunter-compass.name",
                "<gradient:#B3001B:#FF4D4D><bold>HUNTER COMPASS</bold></gradient>"
        );
        meta.displayName(plugin.parse(rawName).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));

        List<String> loreRaw = plugin.getConfig().getStringList("hunter-compass.lore");
        if (!loreRaw.isEmpty()) {
            meta.lore(loreRaw.stream()
                    .map(l -> plugin.parse(l).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
                    .toList());
        }
        if (plugin.getConfig().getBoolean("hunter-compass.enchantment-glint", true)) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (meta instanceof CompassMeta cm) {
            cm.setLodestoneTracked(false);
        }

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(registry.getHunterCompassKey(), PersistentDataType.BYTE, (byte) 1);
        pdc.set(uidKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        compass.setItemMeta(meta);
        return compass;
    }

    public ItemStack createStolenHeartItem() {
        String matName = plugin.getConfig().getString("hunter-compass.heart-transfer.builtin.heart-item-material", "NETHER_STAR");
        Material mat = Material.matchMaterial(matName);
        if (mat == null || mat.isAir()) mat = Material.NETHER_STAR;
        ItemStack heart = new ItemStack(mat, 1);
        ItemMeta meta = heart.getItemMeta();
        if (meta == null) return heart;
        String rawName = plugin.getConfig().getString("hunter-compass.heart-transfer.builtin.heart-item-name", "<red><bold>❤ Stolen Heart</bold></red>");
        meta.displayName(plugin.parse(rawName).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        List<String> loreRaw = plugin.getConfig().getStringList("hunter-compass.heart-transfer.builtin.heart-item-lore");
        if (!loreRaw.isEmpty()) {
            meta.lore(loreRaw.stream()
                    .map(l -> plugin.parse(l).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
                    .toList());
        }
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(heartKey, PersistentDataType.BYTE, (byte) 1);
        heart.setItemMeta(meta);
        return heart;
    }

    public String getOrAssignUid(ItemStack compass) {
        if (!isHunterCompass(compass)) return null;
        ItemMeta meta = compass.getItemMeta();
        if (meta == null) return null;
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String uid = pdc.get(uidKey, PersistentDataType.STRING);
        if (uid == null || uid.isBlank()) {
            uid = UUID.randomUUID().toString();
            pdc.set(uidKey, PersistentDataType.STRING, uid);
            compass.setItemMeta(meta);
        }
        return uid;
    }

    private void pointCompassTo(ItemStack compass, Location targetLoc) {
        if (!isHunterCompass(compass) || targetLoc == null || targetLoc.getWorld() == null) return;
        ItemMeta meta = compass.getItemMeta();
        if (meta instanceof CompassMeta cm) {
            cm.setLodestone(targetLoc);
            cm.setLodestoneTracked(false);
            compass.setItemMeta(cm);
        }
    }

    private void clearCompassTarget(ItemStack compass) {
        if (!isHunterCompass(compass)) return;
        ItemMeta meta = compass.getItemMeta();
        if (meta instanceof CompassMeta cm) {
            cm.setLodestone(null);
            cm.setLodestoneTracked(false);
            compass.setItemMeta(cm);
        }
    }

    private ItemStack findCompassInPlayer(Player p, String preferredUid) {
        if (p == null) return null;
        PlayerInventory inv = p.getInventory();
        ItemStack fallback = null;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (isHunterCompass(item)) {
                if (preferredUid == null || preferredUid.equals(getOrAssignUid(item))) return item;
                if (fallback == null) fallback = item;
            }
        }
        if (isHunterCompass(inv.getItemInOffHand())) {
            if (preferredUid == null || preferredUid.equals(getOrAssignUid(inv.getItemInOffHand()))) return inv.getItemInOffHand();
            if (fallback == null) fallback = inv.getItemInOffHand();
        }
        return fallback;
    }

    private boolean removeCompassFromPlayer(Player p, String preferredUid) {
        if (p == null) return false;
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (isHunterCompass(item) && (preferredUid == null || preferredUid.equals(getOrAssignUid(item)))) {
                inv.setItem(i, null);
                return true;
            }
        }
        if (isHunterCompass(inv.getItemInOffHand())
                && (preferredUid == null || preferredUid.equals(getOrAssignUid(inv.getItemInOffHand())))) {
            inv.setItemInOffHand(null);
            return true;
        }
        if (preferredUid != null) return removeCompassFromPlayer(p, null);
        return false;
    }

    // --- Unlimited Crafting ---
    public void syncRecipe() {
        Bukkit.removeRecipe(recipeKey);
        if (!plugin.getConfig().getBoolean("hunter-compass.crafting.enabled", true)) {
            for (Player p : Bukkit.getOnlinePlayers()) p.undiscoverRecipe(recipeKey);
            return;
        }
        List<String> shape = plugin.getConfig().getStringList("hunter-compass.crafting.shape");
        if (shape.size() != 3) shape = List.of("DGD", "OKO", "DTD");
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, createHunterCompass());
        recipe.shape(shape.get(0), shape.get(1), shape.get(2));
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("hunter-compass.crafting.ingredients");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                if (key.length() != 1) continue;
                Material mat = Material.matchMaterial(sec.getString(key, ""));
                if (mat != null && !mat.isAir()) recipe.setIngredient(key.charAt(0), mat);
            }
        } else {
            recipe.setIngredient('D', Material.DIAMOND_BLOCK);
            recipe.setIngredient('G', Material.ENCHANTED_GOLDEN_APPLE);
            recipe.setIngredient('O', Material.OMINOUS_TRIAL_KEY);
            recipe.setIngredient('K', Material.COMPASS);
            recipe.setIngredient('T', Material.TRIAL_KEY);
        }
        Bukkit.addRecipe(recipe);
        for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepCraft(PrepareItemCraftEvent event) {
        Recipe r = event.getRecipe();
        if (r instanceof Keyed keyed && keyed.getKey().equals(recipeKey)) {
            event.getInventory().setResult(createHunterCompass());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        Recipe r = event.getRecipe();
        if (!(r instanceof Keyed keyed) || !keyed.getKey().equals(recipeKey)) return;
        if (!(event.getWhoClicked() instanceof Player player)) { event.setCancelled(true); return; }
        if (event.getAction() == InventoryAction.NOTHING) return;

        if (event.isShiftClick()) {
            event.setCancelled(true);
            ItemStack[] m = event.getInventory().getMatrix();
            int count = Integer.MAX_VALUE;
            for (ItemStack s : m) {
                if (s != null && !s.getType().isAir()) count = Math.min(count, s.getAmount());
            }
            if (count <= 0 || count == Integer.MAX_VALUE) return;
            for (int i = 0; i < m.length; i++) {
                ItemStack s = m[i];
                if (s != null && !s.getType().isAir()) {
                    int rem = s.getAmount() - count;
                    if (rem > 0) s.setAmount(rem); else m[i] = null;
                }
            }
            event.getInventory().setMatrix(m);
            for (int c = 0; c < count; c++) {
                Map<Integer, ItemStack> ov = player.getInventory().addItem(createHunterCompass());
                ov.values().forEach(d -> player.getWorld().dropItemNaturally(player.getLocation(), d));
            }
        }
    }

    // --- GUI ---
    public void openTargetGui(Player hunter, ItemStack compass, int page) {
        if (hunter == null || !isHunterCompass(compass)) return;
        boolean exclCreative = plugin.getConfig().getBoolean("hunter-compass.hunt.exclude-creative-targets", false);
        List<Player> candidates = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getUniqueId().equals(hunter.getUniqueId())) continue;
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            if (exclCreative && p.getGameMode() == GameMode.CREATIVE) continue;
            if (p.hasPermission("tearssmp.hunter.exempt")) continue;
            if (!hunter.canSee(p)) continue;
            candidates.add(p);
        }
        if (candidates.isEmpty()) {
            hunter.sendActionBar(plugin.rawMsg("no-online-targets"));
            hunter.playSound(hunter.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f);
            return;
        }
        candidates.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));

        int totalPages = Math.max(1, (int) Math.ceil(candidates.size() / (double) PAGE_SLOTS));
        int safePage = Math.max(0, Math.min(totalPages - 1, page));
        TargetGuiHolder holder = new TargetGuiHolder(safePage, getOrAssignUid(compass));
        Inventory inv = Bukkit.createInventory(holder, GUI_SIZE,
                plugin.parse("<dark_red><bold>Hunter Compass</bold></dark_red> <dark_gray>»</dark_gray> <gray>Select Target (" + (safePage + 1) + "/" + totalPages + ")</gray>"));
        holder.setInventory(inv);

        int start = safePage * PAGE_SLOTS;
        int end = Math.min(candidates.size(), start + PAGE_SLOTS);
        for (int i = start; i < end; i++) {
            Player c = candidates.get(i);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD, 1);
            if (head.getItemMeta() instanceof SkullMeta sm) {
                sm.setOwningPlayer(c);
                sm.displayName(plugin.parse("<red><bold>" + c.getName() + "</bold></red>").decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
                List<Component> lore = new ArrayList<>();
                boolean sameDim = hunter.getWorld().getUID().equals(c.getWorld().getUID());
                if (isBeingHunted(c.getUniqueId())) lore.add(noItalic("<dark_red>Already being hunted</dark_red>"));
                else if (!sameDim) lore.add(noItalic("<red>Different Dimension</red>"));
                else lore.add(noItalic("<green>Click to Hunt</green>"));
                sm.lore(lore);
                sm.getPersistentDataContainer().set(guiTargetKey, PersistentDataType.STRING, c.getUniqueId().toString());
                head.setItemMeta(sm);
            }
            inv.setItem(i - start, head);
        }

        ItemStack pane = guiIcon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int s = 45; s < GUI_SIZE; s++) inv.setItem(s, pane);
        if (safePage > 0) inv.setItem(BTN_PREV, guiIcon(Material.ARROW, "<yellow><bold>« Previous</bold></yellow>", List.of()));
        inv.setItem(BTN_INFO, guiIcon(Material.COMPASS, "<gold><bold>Select Target</bold></gold>",
                List.of("<gray>Must be in the same dimension.</gray>", "<dark_gray>No distance shown until 500 blocks.</dark_gray>")));
        if (safePage < totalPages - 1) inv.setItem(BTN_NEXT, guiIcon(Material.ARROW, "<yellow><bold>Next »</bold></yellow>", List.of()));

        hunter.openInventory(inv);
        hunter.playSound(hunter.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.15f);
    }

    private ItemStack guiIcon(Material m, String name, List<String> lore) {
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

    // --- Hunt Lifecycle ---
    public boolean startHunt(Player hunter, Player target, ItemStack compass) {
        if (hunter == null || target == null || !target.isOnline() || hunter.getUniqueId().equals(target.getUniqueId())) return false;
        if (byHunter.containsKey(hunter.getUniqueId())) {
            hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.already-hunting", "").replace("{target}", byHunter.get(hunter.getUniqueId()).targetName)));
            return false;
        }
        if (byTarget.containsKey(target.getUniqueId())) {
            hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.target-already-hunted", "").replace("{target}", target.getName())));
            return false;
        }
        if (!hunter.getWorld().getUID().equals(target.getWorld().getUID())) {
            hunter.sendMessage(plugin.msg("wrong-dimension"));
            hunter.playSound(hunter.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
            return false;
        }

        int escapeSec = Math.max(60, plugin.getConfig().getInt("hunter-compass.hunt.escape-timer-seconds", 3600));
        HuntSession s = new HuntSession(hunter.getUniqueId(), hunter.getName(), target.getUniqueId(), target.getName(), getOrAssignUid(compass), escapeSec);
        byHunter.put(hunter.getUniqueId(), s);
        byTarget.put(target.getUniqueId(), s);

        if (plugin.getConfig().getBoolean("hunter-compass.hunt.block-elytra", true) && target.isGliding()) {
            target.setGliding(false);
        }
        pointCompassTo(compass, target.getLocation());

        hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                + plugin.getConfig().getString("messages.hunt-started-hunter", "").replace("{target}", target.getName())));
        hunter.playSound(hunter.getLocation(), Sound.ITEM_LODESTONE_COMPASS_LOCK, 1.0f, 1.15f);

        target.sendActionBar(plugin.rawMsg("being-hunted-actionbar"));
        target.playSound(target.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 0.9f);
        return true;
    }

    public boolean forceCancelHuntFor(UUID anyId) {
        HuntSession s = byHunter.get(anyId);
        if (s == null) s = byTarget.get(anyId);
        if (s == null) return false;
        removeSession(s);
        Player h = Bukkit.getPlayer(s.hunterId);
        if (h != null && h.isOnline()) {
            ItemStack c = findCompassInPlayer(h, s.compassUid);
            if (c != null) clearCompassTarget(c);
            h.sendMessage(plugin.msg("hunting-over"));
        }
        Player t = Bukkit.getPlayer(s.targetId);
        if (t != null && t.isOnline()) t.sendMessage(plugin.msg("hunting-over"));
        return true;
    }

    // --- Events ---
    @EventHandler(priority = EventPriority.HIGH)
    public void onRightClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND && event.getHand() != EquipmentSlot.OFF_HAND) return;
        Action act = event.getAction();
        if (act != Action.RIGHT_CLICK_AIR && act != Action.RIGHT_CLICK_BLOCK) return;

        Player p = event.getPlayer();
        ItemStack item = event.getItem();

        if (isActivelyRestricted(p.getUniqueId())) {
            if (item != null && item.getType() == Material.TRIDENT
                    && plugin.getConfig().getBoolean("hunter-compass.hunt.block-trident", true)) {
                event.setCancelled(true);
                p.sendActionBar(plugin.rawMsg("trident-blocked"));
                return;
            }
            if (item != null && item.getType() == Material.FIREWORK_ROCKET
                    && plugin.getConfig().getBoolean("hunter-compass.hunt.block-elytra", true)) {
                ItemStack chest = p.getInventory().getChestplate();
                if (chest != null && chest.getType() == Material.ELYTRA) {
                    event.setCancelled(true);
                    p.sendActionBar(plugin.rawMsg("elytra-blocked"));
                    return;
                }
            }
        }

        if (isStolenHeart(item)) {
            event.setCancelled(true);
            int maxHearts = Math.max(1, plugin.getConfig().getInt("hunter-compass.heart-transfer.builtin.max-hearts", 20));
            double maxHp = maxHearts * 2.0;
            AttributeInstance attr = p.getAttribute(Attribute.MAX_HEALTH);
            if (attr == null) return;
            if (attr.getBaseValue() >= maxHp) {
                p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.heart-maxed", "").replace("{max}", String.valueOf(maxHearts))));
                return;
            }
            attr.setBaseValue(Math.min(maxHp, attr.getBaseValue() + 2.0));
            item.setAmount(item.getAmount() - 1);
            p.sendActionBar(plugin.rawMsg("heart-consumed"));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.3f);
            return;
        }

        if (!isHunterCompass(item)) return;
        event.setCancelled(true);
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        lastCompassClickTick.put(p.getUniqueId(), Bukkit.getCurrentTick());

        HuntSession active = byHunter.get(p.getUniqueId());
        if (active != null) {
            Player t = Bukkit.getPlayer(active.targetId);
            if (t != null && t.isOnline() && !p.getWorld().getUID().equals(t.getWorld().getUID())) {
                p.sendMessage(plugin.msg("wrong-dimension"));
            } else {
                p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.already-hunting", "").replace("{target}", active.targetName)));
            }
            return;
        }
        openTargetGui(p, item, 0);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTargetGuiClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof TargetGuiHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player hunter)) return;
        int raw = event.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) return;
        ItemStack compass = findCompassInPlayer(hunter, holder.getCompassUid());
        if (compass == null) { hunter.closeInventory(); return; }

        if (raw == BTN_PREV && holder.getPage() > 0) { openTargetGui(hunter, compass, holder.getPage() - 1); return; }
        if (raw == BTN_NEXT) { openTargetGui(hunter, compass, holder.getPage() + 1); return; }

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String uuidRaw = clicked.getItemMeta().getPersistentDataContainer().get(guiTargetKey, PersistentDataType.STRING);
        if (uuidRaw == null || uuidRaw.isBlank()) return;
        hunter.closeInventory();
        try {
            Player target = Bukkit.getPlayer(UUID.fromString(uuidRaw));
            if (target == null || !target.isOnline()) { hunter.sendActionBar(plugin.rawMsg("no-online-targets")); return; }
            startHunt(hunter, target, compass);
        } catch (IllegalArgumentException ignored) {}
    }

    // Block TP commands for HUNTED player ONLY (Hunter CAN TP freely!)
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHuntedTpCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        if (!plugin.getConfig().getBoolean("hunter-compass.hunt.block-hunted-tp", true)) return;
        if (!isBeingHunted(p.getUniqueId())) return;

        String msg = event.getMessage().trim();
        if (!msg.startsWith("/")) return;
        String cmd = msg.substring(1).split("\s+")[0].toLowerCase(Locale.ROOT);
        int colon = cmd.indexOf(':');
        if (colon >= 0) cmd = cmd.substring(colon + 1);

        Set<String> blocked = new HashSet<>();
        for (String c : plugin.getConfig().getStringList("hunter-compass.hunt.blocked-tp-commands")) {
            blocked.add(c.toLowerCase(Locale.ROOT));
        }
        if (blocked.contains(cmd)) {
            event.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("hunted-tp-blocked"));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.75f);
        }
    }

    // Block COMMAND/PLUGIN teleports for HUNTED player (Pearls & Chorus Fruit ALLOWED!),
    // AND block right-click compass-TP glitch from third-party plugins (only within 2 ticks of right-clicking compass,
    // so Hunter can still use /tpa /home /spawn freely while holding Hunter Compass!)
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleportGuard(PlayerTeleportEvent event) {
        Player p = event.getPlayer();
        PlayerTeleportEvent.TeleportCause cause = event.getCause();

        // Always allow Ender Pearls, Chorus Fruit, Portals, Beds, Mounts
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY
                || cause == PlayerTeleportEvent.TeleportCause.DISMOUNT
                || cause == PlayerTeleportEvent.TeleportCause.EXIT_BED) {
            return;
        }

        // 1. Hunted player cannot use plugin/command teleports
        if (plugin.getConfig().getBoolean("hunter-compass.hunt.block-hunted-tp", true)
                && isBeingHunted(p.getUniqueId())
                && (cause == PlayerTeleportEvent.TeleportCause.COMMAND || cause == PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            event.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("hunted-tp-blocked"));
            return;
        }

        // 2. Block WorldEdit/Essentials right-click compass-TP glitch ONLY right when compass was clicked
        Integer clickTick = lastCompassClickTick.get(p.getUniqueId());
        if (clickTick != null && (Bukkit.getCurrentTick() - clickTick) <= 2
                && (cause == PlayerTeleportEvent.TeleportCause.PLUGIN || cause == PlayerTeleportEvent.TeleportCause.COMMAND)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p
                && plugin.getConfig().getBoolean("hunter-compass.hunt.block-elytra", true)
                && isActivelyRestricted(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("elytra-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTridentLaunch(ProjectileLaunchEvent e) {
        if (e.getEntity() instanceof Trident tr && tr.getShooter() instanceof Player p
                && plugin.getConfig().getBoolean("hunter-compass.hunt.block-trident", true)
                && isActivelyRestricted(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("trident-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRiptide(PlayerRiptideEvent e) {
        if (plugin.getConfig().getBoolean("hunter-compass.hunt.block-trident", true)
                && isActivelyRestricted(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(plugin.rawMsg("trident-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTridentMelee(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p
                && plugin.getConfig().getBoolean("hunter-compass.hunt.block-trident", true)
                && plugin.getConfig().getBoolean("hunter-compass.hunt.block-trident-melee", true)
                && p.getInventory().getItemInMainHand().getType() == Material.TRIDENT
                && isActivelyRestricted(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(plugin.rawMsg("trident-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player p = event.getPlayer();
        UUID id = p.getUniqueId();
        HuntSession asTarget = byTarget.get(id);
        if (asTarget != null) {
            Player hunter = Bukkit.getPlayer(asTarget.hunterId);
            if (hunter != null && hunter.isOnline()) {
                boolean same = hunter.getWorld().getUID().equals(p.getWorld().getUID());
                if (!same && !asTarget.pausedForDimension) {
                    asTarget.pausedForDimension = true;
                    hunter.sendMessage(plugin.msg("dimension-paused-hunter"));
                    updateBossBars(asTarget, hunter, p);
                } else if (same && asTarget.pausedForDimension) {
                    resumeDimension(asTarget, hunter, p);
                }
            }
        }
        HuntSession asHunter = byHunter.get(id);
        if (asHunter != null) {
            Player target = Bukkit.getPlayer(asHunter.targetId);
            if (target != null && target.isOnline()) {
                boolean same = p.getWorld().getUID().equals(target.getWorld().getUID());
                if (same && asHunter.pausedForDimension) resumeDimension(asHunter, p, target);
                else if (!same && !asHunter.pausedForDimension) {
                    asHunter.pausedForDimension = true;
                    p.sendMessage(plugin.msg("wrong-dimension"));
                    updateBossBars(asHunter, p, target);
                }
            }
        }
    }

    private void resumeDimension(HuntSession s, Player h, Player t) {
        s.pausedForDimension = false;
        if (plugin.getConfig().getBoolean("hunter-compass.hunt.block-elytra", true) && t.isGliding()) t.setGliding(false);
        h.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                + plugin.getConfig().getString("messages.dimension-resumed-hunter", "").replace("{target}", t.getName())));
        t.sendActionBar(plugin.rawMsg("being-hunted-actionbar"));
        t.sendMessage(plugin.msg("dimension-resumed-target"));
        updateBossBars(s, h, t);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeathPre(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        HuntSession s = byTarget.get(victim.getUniqueId());
        if (s == null || deathSnapshots.containsKey(victim.getUniqueId())) return;
        Player hunter = Bukkit.getPlayer(s.hunterId);
        deathSnapshots.put(victim.getUniqueId(), new DeathSnapshot(
                getMaxHealth(victim),
                (hunter != null && hunter.isOnline()) ? getMaxHealth(hunter) : -1.0,
                combatLogKilling.contains(victim.getUniqueId())
        ));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        if (isBeingHunted(e.getEntity().getUniqueId())) {
            completeHuntOnDeath(e.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        verifyPendingDeduction(e.getPlayer(), true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent e) {
        Player target = e.getPlayer();
        lastCompassClickTick.remove(target.getUniqueId());
        HuntSession s = byTarget.get(target.getUniqueId());
        if (s == null) return;

        int maxStrikes = Math.max(1, plugin.getConfig().getInt("hunter-compass.hunt.max-disconnect-strikes", 3));
        int strikes = disconnectStrikes.merge(target.getUniqueId(), 1, Integer::sum);
        saveState();

        if (strikes >= maxStrikes) {
            UUID tid = target.getUniqueId();
            Player h = Bukkit.getPlayer(s.hunterId);
            combatLogKilling.add(tid);
            deathSnapshots.put(tid, new DeathSnapshot(getMaxHealth(target), (h != null && h.isOnline()) ? getMaxHealth(h) : -1.0, true));

            Bukkit.broadcast(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.combat-log-death-broadcast", "").replace("{target}", target.getName())));
            target.setHealth(0.0);
            if (byTarget.containsKey(tid)) completeHuntOnDeath(target);
            combatLogKilling.remove(tid);
            deathSnapshots.remove(tid);
            return;
        }

        removeSession(s);
        Player hunter = Bukkit.getPlayer(s.hunterId);
        if (hunter != null && hunter.isOnline()) {
            ItemStack c = findCompassInPlayer(hunter, s.compassUid);
            if (c != null) clearCompassTarget(c);
            hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.disconnect-cancelled-hunter", "")
                    .replace("{target}", target.getName())
                    .replace("{strikes}", String.valueOf(strikes))
                    .replace("{max}", String.valueOf(maxStrikes))));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (plugin.getConfig().getBoolean("hunter-compass.crafting.enabled", true)) p.discoverRecipe(recipeKey);
        if (pendingCompassRemovals.remove(id)) {
            saveState();
            removeCompassFromPlayer(p, null);
            p.sendMessage(plugin.msg("hunting-over"));
        }
        Integer pendingH = pendingHeartRewards.remove(id);
        if (pendingH != null && pendingH > 0) {
            saveState();
            for (int i = 0; i < pendingH; i++) {
                Map<Integer, ItemStack> ov = p.getInventory().addItem(createStolenHeartItem());
                ov.values().forEach(d -> p.getWorld().dropItemNaturally(p.getLocation(), d));
            }
        }
        verifyPendingDeduction(p, false);
        HuntSession asH = byHunter.get(id);
        if (asH != null && asH.closeRangeTriggered) {
            asH.hunterBar = null;
            updateBossBars(asH, p, Bukkit.getPlayer(asH.targetId));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemDmg(EntityDamageEvent e) {
        if (plugin.getConfig().getBoolean("hunter-compass.indestructible-drop", true)
                && e.getEntity() instanceof Item it && isHunterCompass(it.getItemStack())
                && e.getCause() != EntityDamageEvent.DamageCause.VOID) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemCombust(EntityCombustEvent e) {
        if (plugin.getConfig().getBoolean("hunter-compass.indestructible-drop", true)
                && e.getEntity() instanceof Item it && isHunterCompass(it.getItemStack())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepEnchant(PrepareItemEnchantEvent e) { if (isHunterCompass(e.getItem())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent e) { if (isHunterCompass(e.getItem())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGrind(PrepareGrindstoneEvent e) {
        GrindstoneInventory inv = e.getInventory();
        if (isHunterCompass(inv.getUpperItem()) || isHunterCompass(inv.getLowerItem())) e.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSmith(PrepareSmithingEvent e) {
        for (ItemStack it : e.getInventory().getContents()) { if (isHunterCompass(it)) { e.setResult(null); return; } }
    }

    private void completeHuntOnDeath(Player victim) {
        UUID vid = victim.getUniqueId();
        HuntSession s = byTarget.remove(vid);
        if (s == null) return;
        byHunter.remove(s.hunterId);
        cleanupBossBars(s);
        resetDisconnectStrikes(vid);

        DeathSnapshot snap = deathSnapshots.remove(vid);
        boolean isQuitKill = (snap != null && snap.isQuitKill()) || combatLogKilling.contains(vid);
        double vPre = (snap != null) ? snap.victimPreHp() : getMaxHealth(victim);
        double hPre = (snap != null) ? snap.hunterPreHp() : -1.0;

        Player hunter = Bukkit.getPlayer(s.hunterId);
        processExactHeartTransfer(s, hunter, victim, vPre, hPre, isQuitKill);

        if (hunter != null && hunter.isOnline()) removeCompassFromPlayer(hunter, s.compassUid);
        else { pendingCompassRemovals.add(s.hunterId); saveState(); }

        Component over = plugin.msg("hunting-over");
        if (!isQuitKill && victim.isOnline()) victim.sendMessage(over);
        if (hunter != null && hunter.isOnline()) {
            hunter.sendMessage(over);
            hunter.playSound(hunter.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        }
    }

    private void processExactHeartTransfer(HuntSession s, Player onlineHunter, Player victim, double vPre, double hPre, boolean isQuitKill) {
        if (!plugin.getConfig().getBoolean("hunter-compass.heart-transfer.enabled", true)) return;
        String mode = plugin.getConfig().getString("hunter-compass.heart-transfer.mode", "BUILTIN").trim().toUpperCase(Locale.ROOT);
        int minH = Math.max(1, plugin.getConfig().getInt("hunter-compass.heart-transfer.builtin.min-hearts", 1));
        double minHp = minH * 2.0;

        if (plugin.getConfig().getBoolean("hunter-compass.heart-transfer.prevent-dupe-at-min-hearts", true) && vPre <= minHp + 0.01) {
            if (onlineHunter != null && onlineHunter.isOnline()) {
                onlineHunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                        + plugin.getConfig().getString("messages.heart-none-left", "").replace("{target}", victim.getName())));
            }
            return;
        }

        double expectedVictimHp = Math.max(minHp, vPre - 2.0);
        UUID vid = victim.getUniqueId();
        UUID hid = s.hunterId;

        if (isQuitKill) {
            boolean runCmdRejoin = "COMMANDS".equals(mode)
                    && plugin.getConfig().getBoolean("hunter-compass.heart-transfer.commands.run-victim-command-on-rejoin-if-quit", true);
            pendingHeartDeductions.put(vid, new PendingHeartDeduction(expectedVictimHp, s.hunterName, runCmdRejoin, true));
            saveState();

            if ("COMMANDS".equals(mode)) {
                if (!runCmdRejoin) runCmds("hunter-compass.heart-transfer.commands.on-deduct-victim", s.hunterName, victim.getName());
                runCmds("hunter-compass.heart-transfer.commands.on-reward-hunter", s.hunterName, victim.getName());
            } else {
                enforceMaxHealth(victim, expectedVictimHp);
                deliverHeart(hid, onlineHunter);
            }
            notifyHunterHeart(onlineHunter, victim.getName());
            return;
        }

        pendingHeartDeductions.put(vid, new PendingHeartDeduction(expectedVictimHp, s.hunterName, false, false));
        saveState();

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player lv = Bukkit.getPlayer(vid);
            Player lh = Bukkit.getPlayer(hid);
            boolean alreadyDeducted = false;
            if (lv != null && lv.isOnline()) {
                double nowHp = getMaxHealth(lv);
                alreadyDeducted = nowHp <= expectedVictimHp + 0.01;
                if (Math.abs(nowHp - expectedVictimHp) > 0.01) enforceMaxHealth(lv, expectedVictimHp);
            }
            boolean hunterGotIt = (lh != null && lh.isOnline() && hPre > 0.0 && getMaxHealth(lh) >= hPre + 1.99);
            if ("COMMANDS".equals(mode)) {
                if (!alreadyDeducted) runCmds("hunter-compass.heart-transfer.commands.on-deduct-victim", s.hunterName, victim.getName());
                if (!hunterGotIt) runCmds("hunter-compass.heart-transfer.commands.on-reward-hunter", s.hunterName, victim.getName());
            } else {
                if (!hunterGotIt) deliverHeart(hid, lh);
            }
            if (lv != null && lv.isOnline()) {
                lv.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                        + plugin.getConfig().getString("messages.heart-lost-target", "").replace("{hunter}", s.hunterName)));
            }
            notifyHunterHeart(lh, victim.getName());
        }, 2L);
    }

    private void verifyPendingDeduction(Player p, boolean isRespawn) {
        UUID id = p.getUniqueId();
        PendingHeartDeduction pending = pendingHeartDeductions.get(id);
        if (pending == null || (!isRespawn && p.isDead())) return;

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || p.isDead()) return;
            PendingHeartDeduction cur = pendingHeartDeductions.remove(id);
            if (cur == null) return;
            saveState();

            double nowHp = getMaxHealth(p);
            double expHp = cur.expectedMaxHp();
            if (cur.runCommandOnRejoin()) {
                if (nowHp > expHp + 0.01) runCmds("hunter-compass.heart-transfer.commands.on-deduct-victim", cur.hunterName(), p.getName());
                Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && !p.isDead()) enforceMaxHealth(p, expHp); }, 2L);
            } else if (Math.abs(nowHp - expHp) > 0.01) {
                enforceMaxHealth(p, expHp);
            }
            if (cur.notifyVictim()) {
                p.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                        + plugin.getConfig().getString("messages.heart-lost-target", "").replace("{hunter}", cur.hunterName())));
            }
        }, isRespawn ? 5L : 10L);
    }

    private void deliverHeart(UUID hid, Player online) {
        if (online != null && online.isOnline()) {
            Map<Integer, ItemStack> ov = online.getInventory().addItem(createStolenHeartItem());
            ov.values().forEach(d -> online.getWorld().dropItemNaturally(online.getLocation(), d));
        } else {
            pendingHeartRewards.merge(hid, 1, Integer::sum);
            saveState();
        }
    }

    private void notifyHunterHeart(Player online, String victimName) {
        if (online != null && online.isOnline()) {
            online.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.heart-transferred-hunter", "").replace("{target}", victimName)));
            online.playSound(online.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
        }
    }

    private void runCmds(String path, String hunterName, String victimName) {
        for (String raw : plugin.getConfig().getStringList(path)) {
            if (raw != null && !raw.isBlank()) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), raw.replace("%hunter%", hunterName).replace("%victim%", victimName));
            }
        }
    }

    private double getMaxHealth(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
        return a != null ? a.getBaseValue() : 20.0;
    }

    private void enforceMaxHealth(Player p, double targetHp) {
        AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
        if (a != null) {
            a.setBaseValue(targetHp);
            if (!p.isDead() && p.getHealth() > targetHp) p.setHealth(targetHp);
        }
    }

    private void tickFast() {
        if (byHunter.isEmpty()) return;
        double range = plugin.getConfig().getDouble("hunter-compass.hunt.close-range-blocks", 500.0);
        double rangeSq = range * range;
        double rayLen = plugin.getConfig().getDouble("hunter-compass.hunt.ray-length-blocks", 24.0);
        double rayStep = Math.max(0.35, plugin.getConfig().getDouble("hunter-compass.hunt.ray-step-blocks", 0.75));
        boolean blockElytra = plugin.getConfig().getBoolean("hunter-compass.hunt.block-elytra", true);

        for (HuntSession s : new ArrayList<>(byHunter.values())) {
            Player h = Bukkit.getPlayer(s.hunterId);
            Player t = Bukkit.getPlayer(s.targetId);
            if (h == null || !h.isOnline() || t == null || !t.isOnline()) continue;

            boolean same = h.getWorld().getUID().equals(t.getWorld().getUID());
            if (!same) {
                if (!s.pausedForDimension) {
                    s.pausedForDimension = true;
                    h.sendMessage(plugin.msg("dimension-paused-hunter"));
                    updateBossBars(s, h, t);
                }
                continue;
            } else if (s.pausedForDimension) {
                resumeDimension(s, h, t);
            }

            if (blockElytra && t.isGliding()) {
                t.setGliding(false);
                t.sendActionBar(plugin.rawMsg("elytra-blocked"));
            }

            ItemStack c = findCompassInPlayer(h, s.compassUid);
            if (c != null) pointCompassTo(c, t.getLocation());

            if (h.getLocation().distanceSquared(t.getLocation()) <= rangeSq) {
                if (!s.closeRangeTriggered) {
                    s.closeRangeTriggered = true;
                    h.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                            + plugin.getConfig().getString("messages.close-range-hunter", "").replace("{target}", t.getName())));
                    t.sendMessage(plugin.msg("close-range-target"));
                    updateBossBars(s, h, t);
                }
                renderRay(h, t, rayLen, rayStep);
            }
        }
    }

    private void renderRay(Player h, Player t, double maxLen, double step) {
        Location start = h.getEyeLocation().add(0, -0.25, 0);
        Location end = t.getLocation().add(0, 1.0, 0);
        Vector delta = end.toVector().subtract(start.toVector());
        double dist = delta.length();
        if (dist < 1.5) return;
        Vector dir = delta.normalize();
        double draw = Math.min(maxLen, dist - 0.5);
        double dy = end.getY() - start.getY();
        Color col = (dy < -8.0) ? Color.fromRGB(255, 110, 20) : (dy > 8.0 ? Color.fromRGB(80, 220, 255) : Color.fromRGB(255, 30, 55));
        Particle.DustOptions dust = new Particle.DustOptions(col, 1.35f);
        Particle.DustOptions tip = new Particle.DustOptions(Color.fromRGB(255, 255, 255), 1.75f);
        for (double d = 1.6; d <= draw; d += step) {
            h.spawnParticle(Particle.DUST, start.clone().add(dir.clone().multiply(d)), 1, 0, 0, 0, 0, dust, true);
        }
        h.spawnParticle(Particle.DUST, start.clone().add(dir.clone().multiply(draw)), 3, 0.08, 0.08, 0.08, 0, tip, true);
    }

    private void tickOneSecond() {
        if (byHunter.isEmpty()) return;
        boolean pauseDim = plugin.getConfig().getBoolean("hunter-compass.hunt.pause-timer-on-dimension-change", true);
        for (HuntSession s : new ArrayList<>(byHunter.values())) {
            Player h = Bukkit.getPlayer(s.hunterId);
            Player t = Bukkit.getPlayer(s.targetId);
            if (t == null || !t.isOnline()) continue;
            if (!s.pausedForDimension) t.sendActionBar(plugin.rawMsg("being-hunted-actionbar"));
            if (s.closeRangeTriggered) {
                if (!s.pausedForDimension || !pauseDim) {
                    s.remainingTimerSeconds--;
                    if (s.remainingTimerSeconds <= 0) {
                        removeSession(s);
                        resetDisconnectStrikes(s.targetId);
                        if (plugin.getConfig().getBoolean("hunter-compass.hunt.consume-compass-on-escape", true)) {
                            if (h != null && h.isOnline()) removeCompassFromPlayer(h, s.compassUid);
                            else { pendingCompassRemovals.add(s.hunterId); saveState(); }
                        }
                        Bukkit.broadcast(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                                + plugin.getConfig().getString("messages.target-escaped-broadcast", "").replace("{target}", s.targetName)));
                        if (h != null && h.isOnline()) h.sendMessage(plugin.msg("hunting-over"));
                        t.sendMessage(plugin.msg("hunting-over"));
                        continue;
                    }
                }
                updateBossBars(s, h, t);
            }
        }
    }

    private void updateBossBars(HuntSession s, Player h, Player t) {
        if (!s.closeRangeTriggered) return;
        float prog = Math.max(0f, Math.min(1f, (float) s.remainingTimerSeconds / (float) s.totalTimerSeconds));
        String time = String.format("%02d:%02d", Math.max(0, s.remainingTimerSeconds) / 60, Math.max(0, s.remainingTimerSeconds) % 60);
        String pTag = s.pausedForDimension ? " <yellow>(PAUSED)</yellow>" : "";
        Component ht = plugin.parse("<dark_red><bold>Hunting " + s.targetName + "</bold></dark_red> <dark_gray>|</dark_gray> <white>" + time + "</white>" + pTag);
        Component tt = plugin.parse("<dark_red><bold>Escape Timer:</bold></dark_red> <white>" + time + "</white>" + pTag);
        BossBar.Color col = s.pausedForDimension ? BossBar.Color.YELLOW : BossBar.Color.RED;

        if (h != null && h.isOnline()) {
            if (s.hunterBar == null) { s.hunterBar = BossBar.bossBar(ht, prog, col, BossBar.Overlay.NOTCHED_12); h.showBossBar(s.hunterBar); }
            else { s.hunterBar.name(ht); s.hunterBar.progress(prog); s.hunterBar.color(col); }
        }
        if (t != null && t.isOnline()) {
            if (s.targetBar == null) { s.targetBar = BossBar.bossBar(tt, prog, col, BossBar.Overlay.NOTCHED_12); t.showBossBar(s.targetBar); }
            else { s.targetBar.name(tt); s.targetBar.progress(prog); s.targetBar.color(col); }
        }
    }

    private void removeSession(HuntSession s) {
        byHunter.remove(s.hunterId);
        byTarget.remove(s.targetId);
        cleanupBossBars(s);
    }

    private void cleanupBossBars(HuntSession s) {
        if (s.hunterBar != null) { Player h = Bukkit.getPlayer(s.hunterId); if (h != null) h.hideBossBar(s.hunterBar); s.hunterBar = null; }
        if (s.targetBar != null) { Player t = Bukkit.getPlayer(s.targetId); if (t != null) t.hideBossBar(s.targetBar); s.targetBar = null; }
    }

    private void loadState() {
        disconnectStrikes.clear();
        pendingCompassRemovals.clear();
        pendingHeartRewards.clear();
        pendingHeartDeductions.clear();
        if (!stateFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(stateFile);
        ConfigurationSection st = y.getConfigurationSection("disconnect-strikes");
        if (st != null) for (String k : st.getKeys(false)) { try { int v = st.getInt(k, 0); if (v > 0) disconnectStrikes.put(UUID.fromString(k), v); } catch (IllegalArgumentException ignored) {} }
        for (String r : y.getStringList("pending-removals")) { try { pendingCompassRemovals.add(UUID.fromString(r)); } catch (IllegalArgumentException ignored) {} }
        ConfigurationSection ph = y.getConfigurationSection("pending-hearts");
        if (ph != null) for (String k : ph.getKeys(false)) { try { int v = ph.getInt(k, 0); if (v > 0) pendingHeartRewards.put(UUID.fromString(k), v); } catch (IllegalArgumentException ignored) {} }
        ConfigurationSection pd = y.getConfigurationSection("pending-deductions");
        if (pd != null) for (String k : pd.getKeys(false)) {
            try {
                double hp = pd.getDouble(k + ".hp", -1.0);
                if (hp > 0.0) pendingHeartDeductions.put(UUID.fromString(k), new PendingHeartDeduction(hp, pd.getString(k + ".hunter", "Hunter"), pd.getBoolean(k + ".cmd", false), pd.getBoolean(k + ".notify", false)));
            } catch (IllegalArgumentException ignored) {}
        }
    }

    private void saveState() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Integer> e : disconnectStrikes.entrySet()) if (e.getValue() > 0) y.set("disconnect-strikes." + e.getKey(), e.getValue());
        y.set("pending-removals", pendingCompassRemovals.stream().map(UUID::toString).toList());
        for (Map.Entry<UUID, Integer> e : pendingHeartRewards.entrySet()) if (e.getValue() > 0) y.set("pending-hearts." + e.getKey(), e.getValue());
        for (Map.Entry<UUID, PendingHeartDeduction> e : pendingHeartDeductions.entrySet()) {
            String b = "pending-deductions." + e.getKey();
            y.set(b + ".hp", e.getValue().expectedMaxHp());
            y.set(b + ".hunter", e.getValue().hunterName());
            y.set(b + ".cmd", e.getValue().runCommandOnRejoin());
            y.set(b + ".notify", e.getValue().notifyVictim());
        }
        try { y.save(stateFile); } catch (IOException e) { plugin.getLogger().warning("Save hunter_state.yml error: " + e.getMessage()); }
    }

    private record DeathSnapshot(double victimPreHp, double hunterPreHp, boolean isQuitKill) {}
    private record PendingHeartDeduction(double expectedMaxHp, String hunterName, boolean runCommandOnRejoin, boolean notifyVictim) {}

    public static final class HuntSession {
        public final UUID hunterId;
        public final String hunterName;
        public final UUID targetId;
        public final String targetName;
        public final String compassUid;
        public final int totalTimerSeconds;
        public int remainingTimerSeconds;
        public boolean closeRangeTriggered = false;
        public boolean pausedForDimension = false;
        public BossBar hunterBar;
        public BossBar targetBar;
        HuntSession(UUID hId, String hName, UUID tId, String tName, String uid, int sec) {
            this.hunterId = hId; this.hunterName = hName; this.targetId = tId; this.targetName = tName; this.compassUid = uid;
            this.totalTimerSeconds = sec; this.remainingTimerSeconds = sec;
        }
    }
}
