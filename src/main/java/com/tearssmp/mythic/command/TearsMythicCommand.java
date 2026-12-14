package com.tearssmp.mythic.command;

import com.tearssmp.mythic.TearsMythicPlugin;
import com.tearssmp.mythic.axe.ArachnaidAxeModule;
import com.tearssmp.mythic.bag.ClericsBagModule;
import com.tearssmp.mythic.core.MythicItemRegistry;
import com.tearssmp.mythic.core.ResourcePackModule;
import com.tearssmp.mythic.crossbow.WizardsCrossbowModule;
import com.tearssmp.mythic.egg.DragonEggModule;
import com.tearssmp.mythic.hunter.HunterCompassModule;
import com.tearssmp.mythic.underworld.UnderworldForgeModule;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class TearsMythicCommand implements CommandExecutor, TabCompleter {

    private final TearsMythicPlugin plugin;
    private final MythicItemRegistry registry;
    private final ResourcePackModule packModule;
    private final ArachnaidAxeModule axeModule;
    private final DragonEggModule eggModule;
    private final ClericsBagModule bagModule;
    private final HunterCompassModule hunterModule;
    private final WizardsCrossbowModule crossbowModule;
    private final UnderworldForgeModule underworldModule;

    public TearsMythicCommand(
            TearsMythicPlugin plugin,
            MythicItemRegistry registry,
            ResourcePackModule packModule,
            ArachnaidAxeModule axeModule,
            DragonEggModule eggModule,
            ClericsBagModule bagModule,
            HunterCompassModule hunterModule,
            WizardsCrossbowModule crossbowModule,
            UnderworldForgeModule underworldModule
    ) {
        this.plugin = plugin;
        this.registry = registry;
        this.packModule = packModule;
        this.axeModule = axeModule;
        this.eggModule = eggModule;
        this.bagModule = bagModule;
        this.hunterModule = hunterModule;
        this.crossbowModule = crossbowModule;
        this.underworldModule = underworldModule;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage(plugin.parse("<dark_red><bold>TearsSMP v2.0.4 Commands:</bold></dark_red>"));
            sender.sendMessage(plugin.parse("<gray>/tsmp give <axe|egg|bag|hunter|crossbow|forge|osc> [player] [color]</gray>"));
            sender.sendMessage(plugin.parse("<gray>/tsmp open</gray> <dark_gray>(Cleric's Bag)</dark_gray> <gray>| /tsmp menu</gray> <dark_gray>(Wizard's Crossbow)</dark_gray>"));
            sender.sendMessage(plugin.parse("<gray>/tsmp charge <0-100> | /tsmp reset [player] | /tsmp unlock [axe|bag|crossbow|all]</gray>"));
            sender.sendMessage(plugin.parse("<gray>/tsmp hunt <cancel|strikes> <player> [reset]</gray>"));
            sender.sendMessage(plugin.parse("<gray>/tsmp uw <tp|buildportal|setportal|setspawn|setforge|setcannon|setescape|rebuild></gray>"));
            sender.sendMessage(plugin.parse("<gray>/tsmp status | /tsmp pack [player] | /tsmp reload</gray>"));
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "give" -> handleGive(sender, args);
            case "open" -> handleOpenBag(sender);
            case "menu" -> handleOpenCrossbow(sender);
            case "charge" -> handleCharge(sender, args);
            case "reset" -> handleReset(sender, args);
            case "unlock" -> handleUnlock(sender, args);
            case "hunt" -> handleHunt(sender, args);
            case "uw", "underworld" -> handleUnderworld(sender, args);
            case "status" -> handleStatus(sender);
            case "pack" -> handlePack(sender, args);
            case "reload" -> {
                if (!sender.hasPermission("tearssmp.admin.reload")) { sender.sendMessage(plugin.msg("no-permission")); return true; }
                plugin.reloadAll();
                sender.sendMessage(plugin.msg("reloaded"));
            }
            default -> sender.sendMessage(plugin.parse("<gray>Unknown subcommand. Run /tsmp for help.</gray>"));
        }
        return true;
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.give")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        if (args.length < 2) {
            sender.sendMessage(plugin.parse("<red>Usage: /tsmp give <axe|egg|bag|hunter|crossbow|forge|osc> [player] [color]</red>"));
            return;
        }
        Player target = (args.length >= 3) ? Bukkit.getPlayerExact(args[2]) : (sender instanceof Player p ? p : null);
        if (target == null) { sender.sendMessage(plugin.parse("<red>Specify an online player.</red>")); return; }

        ItemStack stack;
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "axe", "arachnaid" -> { stack = axeModule.createAxe(); axeModule.claimOrGive(target, false); }
            case "egg", "dragonegg" -> { stack = eggModule.createDragonEgg(); eggModule.updateWielder(target); }
            case "bag", "cleric", "clericsbag" -> {
                Material mat = Material.BUNDLE;
                if (args.length >= 4) { Material p = parseBundle(args[3]); if (p != null) mat = p; }
                stack = bagModule.createBag(mat);
                bagModule.claimOrGive(target, false);
            }
            case "hunter", "huntercompass", "hc" -> stack = hunterModule.createHunterCompass();
            case "crossbow", "wizard", "wc" -> { stack = crossbowModule.createCrossbow(); crossbowModule.claimOrGive(target, false); }
            case "forge", "forgecompass" -> {
                stack = underworldModule.tryClaimUniqueForgeCompass();
                if (stack == null) {
                    sender.sendMessage(plugin.msg("forge-compass-locked"));
                    return;
                }
            }
            case "osc", "orbital", "rod" -> stack = underworldModule.createOrbitalRod(1, 1);
            default -> { sender.sendMessage(plugin.parse("<red>Unknown item: " + args[1] + "</red>")); return; }
        }

        Map<Integer, ItemStack> ov = target.getInventory().addItem(stack);
        ov.values().forEach(d -> target.getWorld().dropItemNaturally(target.getLocation(), d));
        sender.sendMessage(plugin.parse("<green>Gave <white>" + args[1] + "</white> to <white>" + target.getName() + "</white>.</green>"));
    }

    private void handleOpenBag(CommandSender sender) {
        if (!(sender instanceof Player p)) return;
        ItemStack held = p.getInventory().getItemInMainHand();
        if (!bagModule.isBag(held)) held = p.getInventory().getItemInOffHand();
        if (!bagModule.isBag(held)) { p.sendMessage(plugin.parse("<red>Hold a Cleric's Bag first.</red>")); return; }
        bagModule.openGui(p, held);
    }

    private void handleOpenCrossbow(CommandSender sender) {
        if (!(sender instanceof Player p)) return;
        ItemStack held = p.getInventory().getItemInMainHand();
        if (!crossbowModule.isCrossbow(held)) held = p.getInventory().getItemInOffHand();
        if (!crossbowModule.isCrossbow(held)) { p.sendActionBar(plugin.rawMsg("hold-crossbow-first")); return; }
        crossbowModule.openMenu(p, held, 0, "");
    }

    private void handleCharge(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.charge")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        if (args.length < 2) { sender.sendMessage(plugin.parse("<red>Usage: /tsmp charge <0-100></red>")); return; }
        try {
            eggModule.setChargePercent(Integer.parseInt(args[1]));
            sender.sendMessage(plugin.parse("<green>Dragon's Throw charge set to <white>" + eggModule.getChargePercent() + "%</white>.</green>"));
        } catch (NumberFormatException e) { sender.sendMessage(plugin.parse("<red>Enter 0-100.</red>")); }
    }

    private void handleReset(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.reset")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        eggModule.resetBreathCooldown();
        underworldModule.resetCooldowns();
        Player t = (args.length >= 2) ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
        if (t != null) {
            axeModule.resetCooldown(t.getUniqueId());
            crossbowModule.resetCooldown(t.getUniqueId());
        }
        sender.sendMessage(plugin.parse("<green>Reset all ability, Forge Revive, and Orbital Reload cooldowns.</green>"));
    }

    private void handleUnlock(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.unlock")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        String which = (args.length >= 2) ? args[1].toLowerCase(Locale.ROOT) : "all";
        switch (which) {
            case "axe" -> { axeModule.forceUnlock(); sender.sendMessage(plugin.parse("<green>Arachnaid Axe recipe unlocked.</green>")); }
            case "bag" -> { bagModule.forceUnlock(); sender.sendMessage(plugin.parse("<green>Cleric's Bag recipe unlocked.</green>")); }
            case "crossbow", "wc" -> { crossbowModule.forceUnlock(); sender.sendMessage(plugin.parse("<green>Wizard's Crossbow recipe unlocked.</green>")); }
            default -> {
                axeModule.forceUnlock();
                bagModule.forceUnlock();
                crossbowModule.forceUnlock();
                sender.sendMessage(plugin.parse("<green>Unlocked Arachnaid Axe, Cleric's Bag, and Wizard's Crossbow recipes.</green>"));
            }
        }
    }

    private void handleHunt(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.hunt")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        if (args.length < 3) { sender.sendMessage(plugin.parse("<red>Usage: /tsmp hunt <cancel|strikes> <player> [reset]</red>")); return; }
        Player t = Bukkit.getPlayerExact(args[2]);
        if (t == null) { sender.sendMessage(plugin.parse("<red>Player not found: " + args[2] + "</red>")); return; }
        if (args[1].equalsIgnoreCase("cancel")) {
            boolean ok = hunterModule.forceCancelHuntFor(t.getUniqueId());
            sender.sendMessage(plugin.parse(ok ? "<green>Cancelled hunt for " + t.getName() + ".</green>" : "<gray>No active hunt for " + t.getName() + ".</gray>"));
        } else if (args[1].equalsIgnoreCase("strikes")) {
            if (args.length >= 4 && args[3].equalsIgnoreCase("reset")) {
                hunterModule.resetDisconnectStrikes(t.getUniqueId());
                sender.sendMessage(plugin.parse("<green>Reset combat-log strikes for " + t.getName() + ".</green>"));
            } else {
                sender.sendMessage(plugin.parse("<yellow>" + t.getName() + " strikes: <white>" + hunterModule.getDisconnectStrikes(t.getUniqueId()) + "/3</white></yellow>"));
            }
        }
    }

    private void handleUnderworld(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.underworld")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        if (!(sender instanceof Player p)) { sender.sendMessage(plugin.parse("<red>Players only.</red>")); return; }
        if (args.length < 2) {
            sender.sendMessage(plugin.parse("<gray>Usage: /tsmp uw <tp|buildportal|setportal|setspawn|setforge|setcannon|setescape|rebuild></gray>"));
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "tp" -> { underworldModule.teleportToUnderworld(p); p.sendMessage(plugin.parse("<dark_purple>Warped to Underworld.</dark_purple>")); }
            case "buildportal" -> { underworldModule.buildMassiveFarlandsPortal(p.getLocation()); p.sendMessage(plugin.parse("<dark_purple>Built & bound massive Farlands Portal at your location!</dark_purple>")); }
            case "setportal" -> {
                Location l = p.getLocation();
                plugin.getConfig().set("underworld.farlands-portal.world", l.getWorld().getName());
                plugin.getConfig().set("underworld.farlands-portal.x", l.getBlockX());
                plugin.getConfig().set("underworld.farlands-portal.y", l.getBlockY());
                plugin.getConfig().set("underworld.farlands-portal.z", l.getBlockZ());
                plugin.saveConfig();
                p.sendMessage(plugin.parse("<green>Bound Farlands Portal center to your current block.</green>"));
            }
            case "setspawn" -> {
                Location l = p.getLocation();
                plugin.getConfig().set("underworld.spawn.x", l.getX());
                plugin.getConfig().set("underworld.spawn.y", l.getY());
                plugin.getConfig().set("underworld.spawn.z", l.getZ());
                plugin.saveConfig();
                p.sendMessage(plugin.parse("<green>Set Underworld arrival spawn to your location.</green>"));
            }
            case "setforge" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null) { p.sendMessage(plugin.parse("<red>Look directly at the Forge Anvil block (within 6 blocks).</red>")); return; }
                plugin.getConfig().set("underworld.forge-anchor.x", b.getX());
                plugin.getConfig().set("underworld.forge-anchor.y", b.getY());
                plugin.getConfig().set("underworld.forge-anchor.z", b.getZ());
                plugin.saveConfig();
                p.sendMessage(plugin.parse("<green>Bound Forge Revive Anvil to target block.</green>"));
            }
            case "setcannon" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null) { p.sendMessage(plugin.parse("<red>Look directly at the Orbital Cannon Core block (within 6 blocks).</red>")); return; }
                plugin.getConfig().set("underworld.cannon-core.x", b.getX());
                plugin.getConfig().set("underworld.cannon-core.y", b.getY());
                plugin.getConfig().set("underworld.cannon-core.z", b.getZ());
                plugin.saveConfig();
                p.sendMessage(plugin.parse("<green>Bound Orbital Cannon Reloader Core to target block.</green>"));
            }
            case "setescape" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null) { p.sendMessage(plugin.parse("<red>Look directly at the Escape Shrine block (within 6 blocks).</red>")); return; }
                plugin.getConfig().set("underworld.escape-shrine.x", b.getX());
                plugin.getConfig().set("underworld.escape-shrine.y", b.getY());
                plugin.getConfig().set("underworld.escape-shrine.z", b.getZ());
                plugin.saveConfig();
                p.sendMessage(plugin.parse("<green>Bound Soul Sand Pearl Stasis Chamber to target block.</green>"));
            }
            case "rebuild" -> {
                underworldModule.buildStarterSanctuary();
                p.sendMessage(plugin.parse("<green>Rebuilt starter Underworld Forge Temple & Escape Shrine.</green>"));
            }
            default -> p.sendMessage(plugin.parse("<gray>Usage: /tsmp uw <tp|buildportal|setportal|setspawn|setforge|setcannon|setescape|rebuild></gray>"));
        }
    }

    private void handleStatus(CommandSender sender) {
        if (!sender.hasPermission("tearssmp.admin.status")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        sender.sendMessage(plugin.parse(
                "<red>Axe:</red> <white>" + (axeModule.isAxeActive() ? "LOCKED (" + axeModule.getCurrentWielderName() + ")" : "CRAFTABLE")
                        + "</white> <dark_gray>|</dark_gray> <gold>Bag:</gold> <white>" + (bagModule.isBagActive() ? "LOCKED (" + bagModule.getCurrentWielderName() + ")" : "CRAFTABLE")
                        + "</white> <dark_gray>|</dark_gray> <light_purple>Crossbow:</light_purple> <white>" + (crossbowModule.isCrossbowActive() ? "LOCKED (" + crossbowModule.getCurrentWielderName() + ")" : "CRAFTABLE")
                        + "</white> <dark_gray>|</dark_gray> <dark_purple>Egg:</dark_purple> <white>" + eggModule.getCurrentWielderName() + " (" + eggModule.getChargePercent() + "%)</white>"
        ));
        sender.sendMessage(plugin.parse(
                "<gray>Active Hunts:</gray> <white>" + hunterModule.getActiveSessions().size()
                        + "</white> <dark_gray>|</dark_gray> <dark_purple>Forge Revive CD:</dark_purple> <white>" + underworldModule.getRemainingReviveSeconds() + "s</white>"
                        + " <dark_gray>|</dark_gray> <red>OSC Reload CD:</red> <white>" + underworldModule.getRemainingOscReloadSeconds() + "s</white>"
        ));
    }

    private void handlePack(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tearssmp.admin.pack")) { sender.sendMessage(plugin.msg("no-permission")); return; }
        Player t = (args.length >= 2) ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
        if (t != null) { packModule.sendPack(t); sender.sendMessage(plugin.parse("<green>Sent pack to " + t.getName() + ".</green>")); }
    }

    private Material parseBundle(String in) {
        String k = in.trim().toUpperCase(Locale.ROOT);
        if (k.equals("DEFAULT") || k.equals("NORMAL")) return Material.BUNDLE;
        Material d = Material.matchMaterial(k);
        if (d != null && Tag.ITEMS_BUNDLES.isTagged(d)) return d;
        Material s = Material.matchMaterial(k + "_BUNDLE");
        if (s != null && Tag.ITEMS_BUNDLES.isTagged(s)) return s;
        return null;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return List.of("give", "open", "menu", "charge", "reset", "unlock", "hunt", "uw", "status", "pack", "reload").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2) {
            return switch (args[0].toLowerCase(Locale.ROOT)) {
                case "give" -> List.of("axe", "egg", "bag", "hunter", "crossbow", "forge", "osc").stream()
                        .filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
                case "unlock" -> List.of("axe", "bag", "crossbow", "all").stream()
                        .filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
                case "hunt" -> List.of("cancel", "strikes").stream()
                        .filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
                case "uw", "underworld" -> List.of("tp", "buildportal", "setportal", "setspawn", "setforge", "setcannon", "setescape", "rebuild").stream()
                        .filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
                default -> List.of();
            };
        }
        if (args.length == 3 && List.of("give", "hunt").contains(args[0].toLowerCase(Locale.ROOT))) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) names.add(p.getName());
            }
            return names;
        }
        return List.of();
    }
}
