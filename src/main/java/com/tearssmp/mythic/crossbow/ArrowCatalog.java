package com.tearssmp.mythic.crossbow;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ArrowCatalog {

    public static final String DEFAULT_ID = "NORMAL_ARROW";

    private final Map<String, ArrowEntry> byId = new LinkedHashMap<>();
    private final List<ArrowEntry> all = new ArrayList<>();

    public ArrowCatalog() {
        add(new ArrowEntry(DEFAULT_ID, "Arrow (Normal)", Material.ARROW, null, "normal standard arrow"));
        add(new ArrowEntry("SPECTRAL_ARROW", "Spectral Arrow", Material.SPECTRAL_ARROW, null, "spectral glowing arrow"));

        List<ArrowEntry> tipped = new ArrayList<>();
        for (PotionType type : PotionType.values()) {
            String raw = type.name();
            if (raw.equals("WATER") || raw.equals("MUNDANE") || raw.equals("THICK") || raw.equals("AWKWARD")) continue;
            String pretty = "Arrow of " + formatName(raw);
            tipped.add(new ArrowEntry("TIPPED:" + raw, pretty, Material.TIPPED_ARROW, type, (pretty + " " + raw.replace('_', ' ')).toLowerCase(Locale.ROOT)));
        }
        tipped.sort(Comparator.comparing(ArrowEntry::displayName, String.CASE_INSENSITIVE_ORDER));
        for (ArrowEntry e : tipped) add(e);
    }

    private void add(ArrowEntry e) { byId.put(e.id(), e); all.add(e); }
    public List<ArrowEntry> getAll() { return all; }
    public ArrowEntry getById(String id) { return (id == null || id.isBlank()) ? byId.get(DEFAULT_ID) : byId.getOrDefault(id, byId.get(DEFAULT_ID)); }

    public List<ArrowEntry> search(String query) {
        if (query == null || query.isBlank()) return all;
        String[] terms = query.trim().toLowerCase(Locale.ROOT).split("\s+");
        List<ArrowEntry> out = new ArrayList<>();
        for (ArrowEntry e : all) {
            boolean ok = true;
            for (String t : terms) { if (!e.searchText().contains(t)) { ok = false; break; } }
            if (ok) out.add(e);
        }
        return out;
    }

    public ItemStack createProjectileStack(ArrowEntry entry) {
        ArrowEntry safe = entry != null ? entry : byId.get(DEFAULT_ID);
        ItemStack st = new ItemStack(safe.material(), 1);
        if (safe.material() == Material.TIPPED_ARROW && safe.potionType() != null && st.getItemMeta() instanceof PotionMeta pm) {
            pm.setBasePotionType(safe.potionType());
            st.setItemMeta(pm);
        }
        return st;
    }

    private String formatName(String raw) {
        String u = raw.toUpperCase(Locale.ROOT);
        boolean strong = u.startsWith("STRONG_");
        boolean ext = u.startsWith("LONG_");
        String core = strong ? u.substring(7) : (ext ? u.substring(5) : u);
        String pretty = switch (core) {
            case "HEALING" -> "Instant Health";
            case "HARMING" -> "Instant Damage";
            case "SWIFTNESS" -> "Swiftness (Speed)";
            case "LEAPING" -> "Leaping (Jump Boost)";
            case "TURTLE_MASTER" -> "Turtle Master";
            case "SLOW_FALLING" -> "Slow Falling";
            case "WATER_BREATHING" -> "Water Breathing";
            case "FIRE_RESISTANCE" -> "Fire Resistance";
            case "NIGHT_VISION" -> "Night Vision";
            case "WIND_CHARGED" -> "Wind Charging";
            default -> {
                StringBuilder sb = new StringBuilder();
                for (String part : core.toLowerCase(Locale.ROOT).split("_")) {
                    if (part.isEmpty()) continue;
                    if (!sb.isEmpty()) sb.append(' ');
                    sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
                }
                yield sb.toString();
            }
        };
        return strong ? pretty + " II" : (ext ? pretty + " (Extended)" : pretty);
    }

    public record ArrowEntry(String id, String displayName, Material material, PotionType potionType, String searchText) {}
}
