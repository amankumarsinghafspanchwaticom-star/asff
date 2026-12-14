package com.tearssmp.mythic.crossbow;

import com.tearssmp.mythic.TearsMythicPlugin;
import com.tearssmp.mythic.core.MythicItemRegistry;
import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class WizardsCrossbowModule implements Listener {

    public static final int GUI_SIZE = 54;
    public static final int PAGE_SLOTS = 45;
    public static final int BTN_PREV = 45;
    public static final int BTN_SEARCH = 48;
    public static final int BTN_STATUS = 49;
    public static final int BTN_CLEAR = 50;
    public static final int BTN_NEXT = 53;

    private final TearsMythicPlugin plugin;
    private final MythicItemRegistry registry;
    private final ArrowCatalog catalog = new ArrowCatalog();
    private final NamespacedKey uidKey;
    private final NamespacedKey arrowKey;
    private final NamespacedKey guiEntryKey;
    private final NamespacedKey recipeKey;
    private final File stateFile;
    private final File cooldownFile;

    private boolean crossbowActive = false;
    private UUID currentWielderUuid = null;
    private String currentWielderName = "None";

    private final Map<UUID, Long> switchCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastLoadMs = new ConcurrentHashMap<>();
    private final Map<UUID, String> awaitingSearch = new ConcurrentHashMap<>();

    public WizardsCrossbowModule(TearsMythicPlugin plugin, MythicItemRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
        this.uidKey = new NamespacedKey(plugin, "wizards_crossbow_uid");
        this.arrowKey = new NamespacedKey(plugin, "wizards_selected_arrow");
        this.guiEntryKey = new NamespacedKey(plugin, "wizards_gui_arrow_id");
        this.recipeKey = new NamespacedKey(plugin, "wizards_crossbow_recipe");
        this.stateFile = new File(plugin.getDataFolder(), "crossbow_state.yml");
        this.cooldownFile = new File(plugin.getDataFolder(), "crossbow_cooldowns.yml");
    }

    public boolean isCrossbowActive() { return crossbowActive; }
    public String getCurrentWielderName() { return currentWielderName; }

    public void enable() {
        loadData();
        syncRecipe();
    }

    public void reload() { syncRecipe(); }

    public void disable() {
        saveData();
        Bukkit.removeRecipe(recipeKey);
    }

    public boolean isCrossbow(ItemStack item) {
        return registry.identify(item) == MythicItemRegistry.MythicType.WIZARDS_CROSSBOW;
    }

    public ItemStack createCrossbow() {
        ItemStack bow = new ItemStack(Material.CROSSBOW, 1);
        applyMeta(bow, ArrowCatalog.DEFAULT_ID, UUID.randomUUID().toString(), 0);
        return bow;
    }

    public void applyMeta(ItemStack bow, String arrowId, String uid, int damage) {
        if (bow == null || bow.getType() != Material.CROSSBOW) return;
        ItemMeta meta = bow.getItemMeta();
        if (meta == null) return;

        ArrowCatalog.ArrowEntry entry = catalog.getById(arrowId);
        String nameRaw = plugin.getConfig().getString("wizards-crossbow.name", "<gradient:#6A0DAD:#00E5FF><bold>WIZARD'S CROSSBOW</bold></gradient>");
        meta.displayName(plugin.parse(nameRaw).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));

        for (Enchantment e : List.copyOf(meta.getEnchants().keySet())) meta.removeEnchant(e);
        meta.addEnchant(Enchantment.MULTISHOT, Math.max(1, plugin.getConfig().getInt("wizards-crossbow.enchantments.multishot", 2)), true);
        meta.addEnchant(Enchantment.QUICK_CHARGE, Math.max(1, plugin.getConfig().getInt("wizards-crossbow.enchantments.quick-charge", 5)), true);
        meta.addEnchant(Enchantment.MENDING, Math.max(1, plugin.getConfig().getInt("wizards-crossbow.enchantments.mending", 1)), true);
        meta.addEnchant(Enchantment.UNBREAKING, Math.max(1, plugin.getConfig().getInt("wizards-crossbow.enchantments.unbreaking", 3)), true);

        List<Component> lore = new ArrayList<>();
        lore.add(noItalic("<light_purple>Mythic Arcane Weapon</light_purple> <dark_gray>|</dark_gray> <aqua>Unlimited Magical Ammo</aqua>"));
        lore.add(Component.empty());
        lore.add(noItalic("<gray>Selected Arrow:</gray> <aqua><bold>" + entry.displayName() + "</bold></aqua>"));
        lore.add(Component.empty());
        lore.add(noItalic("<gray>▸ Right-Click:</gray> <white>Instant Load & Fire Unlimited Arrows</white>"));
        lore.add(noItalic("<gray>▸ Shift + Right-Click:</gray> <white>Open Arrow & Potion Menu (Search)</white>"));
        lore.add(noItalic("<dark_gray>  2-Min Effect Switch Cooldown | Inventory Only</dark_gray>"));
        meta.lore(lore);

        if (meta instanceof Damageable dmg) dmg.setDamage(Math.max(0, damage));

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(registry.getCrossbowKey(), PersistentDataType.BYTE, (byte) 1);
        pdc.set(uidKey, PersistentDataType.STRING, (uid != null && !uid.isBlank()) ? uid : UUID.randomUUID().toString());
        pdc.set(arrowKey, PersistentDataType.STRING, entry.id());
        bow.setItemMeta(meta);
    }

    public String getOrAssignUid(ItemStack bow) {
        if (!isCrossbow(bow)) return null;
        ItemMeta meta = bow.getItemMeta();
        if (meta == null) return null;
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String uid = pdc.get(uidKey, PersistentDataType.STRING);
        if (uid == null || uid.isBlank()) {
            uid = UUID.randomUUID().toString();
            pdc.set(uidKey, PersistentDataType.STRING, uid);
            bow.setItemMeta(meta);
        }
        return uid;
    }

    public ArrowCatalog.ArrowEntry getSelectedArrow(ItemStack bow) {
        if (!isCrossbow(bow)) return catalog.getById(ArrowCatalog.DEFAULT_ID);
        ItemMeta meta = bow.getItemMeta();
        if (meta == null) return catalog.getById(ArrowCatalog.DEFAULT_ID);
        return catalog.getById(meta.getPersistentDataContainer().get(arrowKey, PersistentDataType.STRING));
    }

    public void setSelectedArrow(ItemStack bow, ArrowCatalog.ArrowEntry entry) {
        if (!isCrossbow(bow) || entry == null) return;
        String uid = getOrAssignUid(bow);
        int dmg = (bow.getItemMeta() instanceof Damageable d) ? d.getDamage() : 0;
        boolean loaded = (bow.getItemMeta() instanceof CrossbowMeta cm) && cm.hasChargedProjectiles();
        applyMeta(bow, entry.id(), uid, dmg);
        if (loaded) loadMagicalAmmo(bow);
    }

    public void loadMagicalAmmo(ItemStack bow) {
        if (!isCrossbow(bow) || !(bow.getItemMeta() instanceof CrossbowMeta cm)) return;
        ArrowCatalog.ArrowEntry sel = getSelectedArrow(bow);
        int count = Math.max(1, Math.min(7, plugin.getConfig().getInt("wizards-crossbow.multishot-2-arrow-count", 5)));
        List<ItemStack> projs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) projs.add(catalog.createProjectileStack(sel));
        cm.setChargedProjectiles(projs);
        bow.setItemMeta(cm);
    }

    public ItemStack findCrossbow(Player p, String uid) {
        if (p == null) return null;
        PlayerInventory inv = p.getInventory();
        ItemStack fb = null;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (isCrossbow(it)) {
                if (uid == null || uid.equals(getOrAssignUid(it))) return it;
                if (fb == null) fb = it;
            }
        }
        if (isCrossbow(inv.getItemInOffHand())) {
            if (uid == null || uid.equals(getOrAssignUid(inv.getItemInOffHand()))) return inv.getItemInOffHand();
            if (fb == null) fb = inv.getItemInOffHand();
        }
        return fb;
    }

    public void claimOrGive(Player p, boolean fromCraft) {
        this.crossbowActive = true;
        if (p != null) { this.currentWielderUuid = p.getUniqueId(); this.currentWielderName = p.getName(); }
        saveState();
        syncRecipe();
        if (!fromCraft && p != null) registry.broadcastWielder(MythicItemRegistry.MythicType.WIZARDS_CROSSBOW, p);
    }

    public void updateWielder(Player p) {
        if (p == null) return;
        boolean changed = !p.getUniqueId().equals(currentWielderUuid);
        this.crossbowActive = true;
        this.currentWielderUuid = p.getUniqueId();
        this.currentWielderName = p.getName();
        saveState();
        syncRecipe();
        if (changed) registry.broadcastWielder(MythicItemRegistry.MythicType.WIZARDS_CROSSBOW, p);
    }

    public void unlockOnLost(String reason) {
        if (!crossbowActive || !plugin.getConfig().getBoolean("wizards-crossbow.unlock-on-lost", true)) return;
        crossbowActive = false;
        currentWielderUuid = null;
        currentWielderName = "None";
        saveState();
        syncRecipe();
        if (plugin.getConfig().getBoolean("wizards-crossbow.broadcast-on-unlock", true)) {
            Bukkit.broadcast(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.crossbow-craft-unlocked-broadcast", "").replace("{reason}", reason)));
        }
    }

    public void forceUnlock() {
        crossbowActive = false;
        currentWielderUuid = null;
        currentWielderName = "None";
        saveState();
        syncRecipe();
    }

    public void resetCooldown(UUID id) { switchCooldowns.remove(id); saveCooldowns(); }

    public long getRemainingCd(UUID id) {
        Long exp = switchCooldowns.get(id);
        if (exp == null) return 0L;
        long rem = exp - System.currentTimeMillis();
        if (rem <= 0L) { switchCooldowns.remove(id); return 0L; }
        return (long) Math.ceil(rem / 1000.0);
    }

    private String fmt(long sec) {
        long m = Math.max(0L, sec) / 60L, s = Math.max(0L, sec) % 60L;
        return m > 0 ? m + "m " + s + "s" : s + "s";
    }

    // --- Recipe (NETHERITE_INGOT corners + OMINOUS_TRIAL_KEY + ENCHANTED_GOLDEN_APPLE + CROSSBOW) ---
    public void syncRecipe() {
        Bukkit.removeRecipe(recipeKey);
        boolean enabled = plugin.getConfig().getBoolean("wizards-crossbow.crafting.enabled", true);
        boolean oneCraft = plugin.getConfig().getBoolean("wizards-crossbow.one-craft-limit", true);

        if (enabled && (!oneCraft || !crossbowActive)) {
            List<String> shape = plugin.getConfig().getStringList("wizards-crossbow.crafting.shape");
            if (shape.size() != 3) shape = List.of("NON", "GCG", "NON");
            ShapedRecipe recipe = new ShapedRecipe(recipeKey, createCrossbow());
            recipe.shape(shape.get(0), shape.get(1), shape.get(2));
            ConfigurationSection sec = plugin.getConfig().getConfigurationSection("wizards-crossbow.crafting.ingredients");
            if (sec != null) {
                for (String k : sec.getKeys(false)) {
                    if (k.length() != 1) continue;
                    Material mat = Material.matchMaterial(sec.getString(k, ""));
                    if (mat != null && !mat.isAir()) {
                        recipe.setIngredient(k.charAt(0), new RecipeChoice.MaterialChoice(mat));
                    }
                }
            } else {
                recipe.setIngredient('N', new RecipeChoice.MaterialChoice(Material.NETHERITE_INGOT));
                recipe.setIngredient('O', new RecipeChoice.MaterialChoice(Material.OMINOUS_TRIAL_KEY));
                recipe.setIngredient('G', new RecipeChoice.MaterialChoice(Material.ENCHANTED_GOLDEN_APPLE));
                recipe.setIngredient('C', new RecipeChoice.MaterialChoice(Material.CROSSBOW));
            }
            Bukkit.addRecipe(recipe);
            for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
        } else {
            for (Player p : Bukkit.getOnlinePlayers()) p.undiscoverRecipe(recipeKey);
        }
    }

    // --- Arrow Selection GUI ---
    public void openMenu(Player p, ItemStack bow, int page, String query) {
        if (p == null || !isCrossbow(bow)) return;
        String q = query != null ? query.trim() : "";
        List<ArrowCatalog.ArrowEntry> results = catalog.search(q);
        int totalPages = Math.max(1, (int) Math.ceil(results.size() / (double) PAGE_SLOTS));
        int safePage = Math.max(0, Math.min(totalPages - 1, page));
        ArrowCatalog.ArrowEntry sel = getSelectedArrow(bow);
        long cd = p.hasPermission("tearssmp.crossbow.cooldown.bypass") ? 0L : getRemainingCd(p.getUniqueId());

        ArrowGuiHolder holder = new ArrowGuiHolder(getOrAssignUid(bow), safePage, q);
        String title = q.isEmpty()
                ? "<dark_purple><bold>Magical Ammunition</bold></dark_purple> <dark_gray>(" + (safePage + 1) + "/" + totalPages + ")</dark_gray>"
                : "<dark_purple><bold>Search:</bold></dark_purple> <aqua>" + q + "</aqua> <dark_gray>(" + (safePage + 1) + "/" + totalPages + ")</dark_gray>";
        Inventory inv = Bukkit.createInventory(holder, GUI_SIZE, plugin.parse(title));
        holder.setInventory(inv);

        if (results.isEmpty()) {
            inv.setItem(22, icon(Material.BARRIER, "<red><bold>No Matching Arrows</bold></red>", List.of("<gray>Query: " + q + "</gray>")));
        } else {
            int start = safePage * PAGE_SLOTS, end = Math.min(results.size(), start + PAGE_SLOTS);
            for (int i = start; i < end; i++) {
                ArrowCatalog.ArrowEntry e = results.get(i);
                ItemStack st = catalog.createProjectileStack(e);
                ItemMeta m = st.getItemMeta();
                if (m != null) {
                    boolean eq = e.id().equals(sel.id());
                    m.displayName(noItalic((eq ? "<green><bold>✔ " : "<aqua>") + e.displayName() + (eq ? "</bold></green>" : "</aqua>")));
                    List<Component> lore = new ArrayList<>();
                    if (eq) { lore.add(noItalic("<green>Currently Equipped</green>")); m.setEnchantmentGlintOverride(true); }
                    else if (cd > 0L) lore.add(noItalic("<red>Cooldown: " + fmt(cd) + "</red>"));
                    else lore.add(noItalic("<yellow>Click to Select</yellow>"));
                    m.lore(lore);
                    m.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
                    m.getPersistentDataContainer().set(guiEntryKey, PersistentDataType.STRING, e.id());
                    st.setItemMeta(m);
                }
                inv.setItem(i - start, st);
            }
        }

        ItemStack pane = icon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int s = 45; s < GUI_SIZE; s++) inv.setItem(s, pane);
        if (safePage > 0) inv.setItem(BTN_PREV, icon(Material.ARROW, "<yellow><bold>« Previous</bold></yellow>", List.of()));
        inv.setItem(BTN_SEARCH, icon(Material.SPYGLASS, "<aqua><bold>Search Arrows</bold></aqua>",
                List.of("<gray>Click to search in chat.</gray>", q.isEmpty() ? "<dark_gray>No active filter</dark_gray>" : "<aqua>Filter: " + q + "</aqua>")));
        inv.setItem(BTN_STATUS, icon(Material.CROSSBOW, "<light_purple><bold>Wizard's Crossbow</bold></light_purple>",
                List.of("<gray>Active:</gray> <aqua>" + sel.displayName() + "</aqua>",
                        cd > 0L ? "<red>Switch CD: " + fmt(cd) + "</red>" : "<green>Switch Ready</green>")));
        if (!q.isEmpty()) inv.setItem(BTN_CLEAR, icon(Material.RED_DYE, "<red><bold>Clear Search</bold></red>", List.of()));
        if (safePage < totalPages - 1) inv.setItem(BTN_NEXT, icon(Material.ARROW, "<yellow><bold>Next »</bold></yellow>", List.of()));
        p.openInventory(inv);
    }

    private ItemStack icon(Material mat, String name, List<String> lore) {
        ItemStack st = new ItemStack(mat, 1);
        ItemMeta m = st.getItemMeta();
        if (m != null) {
            m.displayName(noItalic(name));
            if (!lore.isEmpty()) m.lore(lore.stream().map(this::noItalic).toList());
            st.setItemMeta(m);
        }
        return st;
    }

    private Component noItalic(String s) {
        return plugin.parse(s).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    // --- Combat & GUI Events ---
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND && e.getHand() != EquipmentSlot.OFF_HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack bow = e.getItem();
        if (!isCrossbow(bow)) return;

        Player p = e.getPlayer();
        if (p.isSneaking()) {
            e.setCancelled(true);
            openMenu(p, bow, 0, "");
            p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.7f, 1.35f);
            return;
        }
        if (!(bow.getItemMeta() instanceof CrossbowMeta cm)) return;
        long now = System.currentTimeMillis();
        long delay = Math.max(50L, plugin.getConfig().getLong("wizards-crossbow.reload-delay-ms", 200L));

        if (!cm.hasChargedProjectiles()) {
            e.setCancelled(true);
            loadMagicalAmmo(bow);
            lastLoadMs.put(p.getUniqueId(), now);
            p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_QUICK_CHARGE_3, 0.85f, 1.3f);
            p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.9f, 1.15f);
            if (plugin.getConfig().getBoolean("wizards-crossbow.arcane-particles", true)) {
                p.getWorld().spawnParticle(Particle.DUST, p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.75)),
                        8, 0.15, 0.15, 0.15, 0.0, new Particle.DustOptions(Color.fromRGB(160, 45, 255), 1.1f));
            }
            return;
        }
        Long prev = lastLoadMs.get(p.getUniqueId());
        if (prev != null && (now - prev) < delay) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanillaLoad(EntityLoadCrossbowEvent e) {
        if (!isCrossbow(e.getCrossbow())) return;
        e.setConsumeItem(false);
        Bukkit.getScheduler().runTask(plugin, () -> loadMagicalAmmo(e.getCrossbow()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (!isCrossbow(e.getBow())) return;
        e.setConsumeItem(false);
        if (e.getProjectile() instanceof AbstractArrow arrow) arrow.setPickupStatus(AbstractArrow.PickupStatus.CREATIVE_ONLY);
        if (e.getEntity() instanceof Player p && plugin.getConfig().getBoolean("wizards-crossbow.arcane-particles", true)) {
            p.getWorld().spawnParticle(Particle.DUST, p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.8)),
                    6, 0.15, 0.15, 0.15, 0.0, new Particle.DustOptions(Color.fromRGB(0, 225, 255), 1.0f));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGuiClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof ArrowGuiHolder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) return;
        ItemStack bow = findCrossbow(p, h.getCrossbowUid());
        if (bow == null) { p.closeInventory(); return; }

        if (raw == BTN_PREV && h.getPage() > 0) { openMenu(p, bow, h.getPage() - 1, h.getSearchQuery()); return; }
        if (raw == BTN_NEXT) { openMenu(p, bow, h.getPage() + 1, h.getSearchQuery()); return; }
        if (raw == BTN_CLEAR && !h.getSearchQuery().isEmpty()) { openMenu(p, bow, 0, ""); return; }
        if (raw == BTN_SEARCH) {
            awaitingSearch.put(p.getUniqueId(), h.getCrossbowUid());
            p.closeInventory();
            p.sendMessage(plugin.msg("search-prompt"));
            return;
        }

        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String chosenId = clicked.getItemMeta().getPersistentDataContainer().get(guiEntryKey, PersistentDataType.STRING);
        if (chosenId == null) return;

        ArrowCatalog.ArrowEntry cur = getSelectedArrow(bow);
        ArrowCatalog.ArrowEntry chosen = catalog.getById(chosenId);
        if (cur.id().equals(chosen.id())) {
            p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.arrow-already-selected", "").replace("{arrow}", chosen.displayName())));
            return;
        }
        if (!p.hasPermission("tearssmp.crossbow.cooldown.bypass")) {
            long rem = getRemainingCd(p.getUniqueId());
            if (rem > 0L) {
                p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.switch-on-cooldown", "").replace("{time}", fmt(rem))));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
                return;
            }
            long cdSec = Math.max(0L, plugin.getConfig().getLong("wizards-crossbow.switch-cooldown-seconds", 120L));
            if (cdSec > 0L) { switchCooldowns.put(p.getUniqueId(), System.currentTimeMillis() + cdSec * 1000L); saveCooldowns(); }
        }
        setSelectedArrow(bow, chosen);
        p.closeInventory();
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9f, 1.35f);
        p.sendActionBar(plugin.parse(plugin.getConfig().getString("messages.arrow-selected", "")
                .replace("{arrow}", chosen.displayName())
                .replace("{cd}", fmt(plugin.getConfig().getLong("wizards-crossbow.switch-cooldown-seconds", 120L)))));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSearchChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        String uid = awaitingSearch.remove(p.getUniqueId());
        if (uid == null) return;
        e.setCancelled(true);
        String input = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            if (input.equalsIgnoreCase("cancel")) { p.sendActionBar(plugin.rawMsg("search-cancelled")); return; }
            ItemStack bow = findCrossbow(p, uid);
            if (bow == null) { p.sendActionBar(plugin.rawMsg("hold-crossbow-first")); return; }
            openMenu(p, bow, 0, input.equalsIgnoreCase("clear") ? "" : input);
        });
    }

    // --- 1-Craft Lock & Protection ---
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepCraft(PrepareItemCraftEvent e) {
        Recipe r = e.getRecipe();
        if (!(r instanceof Keyed keyed) || !keyed.getKey().equals(recipeKey)) return;
        if (plugin.getConfig().getBoolean("wizards-crossbow.one-craft-limit", true) && crossbowActive) {
            e.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        Recipe r = e.getRecipe();
        if (!(r instanceof Keyed keyed) || !keyed.getKey().equals(recipeKey)) return;
        if (!(e.getWhoClicked() instanceof Player p)) { e.setCancelled(true); return; }
        if (plugin.getConfig().getBoolean("wizards-crossbow.one-craft-limit", true) && crossbowActive) {
            e.setCancelled(true);
            p.sendMessage(plugin.msg("crossbow-craft-locked"));
            return;
        }
        if (e.getAction() == InventoryAction.NOTHING) return;

        if (e.isShiftClick()) {
            e.setCancelled(true);
            ItemStack[] m = e.getInventory().getMatrix();
            for (int i = 0; i < m.length; i++) {
                ItemStack s = m[i];
                if (s != null && !s.getType().isAir()) { if (s.getAmount() > 1) s.setAmount(s.getAmount() - 1); else m[i] = null; }
            }
            e.getInventory().setMatrix(m);
            Map<Integer, ItemStack> ov = p.getInventory().addItem(createCrossbow());
            ov.values().forEach(d -> p.getWorld().dropItemNaturally(p.getLocation(), d));
        } else {
            ClickType cl = e.getClick();
            if ((cl == ClickType.LEFT || cl == ClickType.RIGHT) && e.getCursor() != null && !e.getCursor().getType().isAir()) { e.setCancelled(true); return; }
            if (cl == ClickType.NUMBER_KEY && p.getInventory().getItem(e.getHotbarButton()) != null && !p.getInventory().getItem(e.getHotbarButton()).getType().isAir()) { e.setCancelled(true); return; }
            if (cl == ClickType.SWAP_OFFHAND && !p.getInventory().getItemInOffHand().getType().isAir()) { e.setCancelled(true); return; }
        }

        claimOrGive(p, true);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        if (plugin.getConfig().getBoolean("wizards-crossbow.broadcast-on-craft", true)) {
            Bukkit.broadcast(plugin.parse(plugin.getConfig().getString("messages.prefix", "")
                    + plugin.getConfig().getString("messages.crossbow-craft-claimed-broadcast", "").replace("{player}", p.getName())));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemDmg(EntityDamageEvent e) {
        if (plugin.getConfig().getBoolean("wizards-crossbow.indestructible-drop", true)
                && e.getEntity() instanceof Item it && isCrossbow(it.getItemStack())
                && e.getCause() != EntityDamageEvent.DamageCause.VOID) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemCombust(EntityCombustEvent e) {
        if (plugin.getConfig().getBoolean("wizards-crossbow.indestructible-drop", true)
                && e.getEntity() instanceof Item it && isCrossbow(it.getItemStack())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDespawn(ItemDespawnEvent e) { if (isCrossbow(e.getEntity().getItemStack())) unlockOnLost("despawned"); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRem(EntityRemoveEvent e) {
        if (!(e.getEntity() instanceof Item it) || !isCrossbow(it.getItemStack())) return;
        if (e.getCause() == EntityRemoveEvent.Cause.DESPAWN) unlockOnLost("despawned");
        else if (e.getCause() == EntityRemoveEvent.Cause.OUT_OF_WORLD) unlockOnLost("fell into the void");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(PlayerItemBreakEvent e) { if (isCrossbow(e.getBrokenItem())) unlockOnLost("broke"); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) { if (e.getEntity() instanceof Player p && isCrossbow(e.getItem().getItemStack())) updateWielder(p); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInvClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline() && findCrossbow(p, null) != null) updateWielder(p); });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInvDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && isCrossbow(e.getOldCursor())) Bukkit.getScheduler().runTask(plugin, () -> { if (p.isOnline() && findCrossbow(p, null) != null) updateWielder(p); });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        boolean can = plugin.getConfig().getBoolean("wizards-crossbow.crafting.enabled", true)
                && (!plugin.getConfig().getBoolean("wizards-crossbow.one-craft-limit", true) || !crossbowActive);
        if (can) p.discoverRecipe(recipeKey); else p.undiscoverRecipe(recipeKey);
        if (findCrossbow(p, null) != null) updateWielder(p);
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) { lastLoadMs.remove(e.getPlayer().getUniqueId()); awaitingSearch.remove(e.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true) public void onPrepEnch(PrepareItemEnchantEvent e) { if (isCrossbow(e.getItem())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true) public void onEnch(EnchantItemEvent e) { if (isCrossbow(e.getItem())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST) public void onGrind(PrepareGrindstoneEvent e) {
        GrindstoneInventory inv = e.getInventory();
        if (isCrossbow(inv.getUpperItem()) || isCrossbow(inv.getLowerItem())) e.setResult(null);
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onSmith(PrepareSmithingEvent e) {
        for (ItemStack it : e.getInventory().getContents()) { if (isCrossbow(it)) { e.setResult(null); return; } }
    }

    private void loadData() {
        if (stateFile.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(stateFile);
            crossbowActive = y.getBoolean("active", false);
            String u = y.getString("wielder-uuid", "");
            if (u != null && !u.isBlank()) { try { currentWielderUuid = UUID.fromString(u); } catch (IllegalArgumentException ignored) {} }
            currentWielderName = y.getString("wielder-name", "None");
        }
        switchCooldowns.clear();
        if (cooldownFile.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(cooldownFile);
            long now = System.currentTimeMillis();
            for (String k : y.getKeys(false)) {
                try { long exp = y.getLong(k, 0L); if (exp > now) switchCooldowns.put(UUID.fromString(k), exp); } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    private void saveData() { saveState(); saveCooldowns(); }

    private void saveState() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        YamlConfiguration y = new YamlConfiguration();
        y.set("active", crossbowActive);
        y.set("wielder-uuid", currentWielderUuid != null ? currentWielderUuid.toString() : "");
        y.set("wielder-name", currentWielderName != null ? currentWielderName : "None");
        try { y.save(stateFile); } catch (IOException e) { plugin.getLogger().warning("Save crossbow_state.yml error: " + e.getMessage()); }
    }

    private void saveCooldowns() {
        if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
        YamlConfiguration y = new YamlConfiguration();
        long now = System.currentTimeMillis();
        switchCooldowns.entrySet().removeIf(e -> e.getValue() <= now);
        for (Map.Entry<UUID, Long> e : switchCooldowns.entrySet()) y.set(e.getKey().toString(), e.getValue());
        try { y.save(cooldownFile); } catch (IOException e) { plugin.getLogger().warning("Save crossbow_cooldowns.yml error: " + e.getMessage()); }
    }
}
