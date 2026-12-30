package pl.aibot.util;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.EquippableComponent;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import pl.aibot.core.BotConfig;
import pl.aibot.core.BotController;

import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * Układ paska: 0 broń, 1 kilof, 2 siekiera, 3 łopata, 4 jedzenie; tarcza w drugiej ręce.
 * Indeksy ekwipunku: 0-8 pasek, 9-35 plecak.
 */
public class InventoryManager {
    public static final int WEAPON = 0, PICKAXE = 1, AXE = 2, SHOVEL = 3, FOOD = 4;
    private static final int OFFHAND_BUTTON = 40;
    private static final Set<Item> BAD_FOOD = Set.of(Items.ROTTEN_FLESH, Items.SPIDER_EYE,
            Items.POISONOUS_POTATO, Items.PUFFERFISH, Items.CHORUS_FRUIT, Items.SUSPICIOUS_STEW, Items.CHICKEN);

    private int cooldown;

    /** Porządkowanie: najwyżej jedna operacja co 10 ticków. */
    public void tick(BotController bot) {
        if (cooldown > 0) { cooldown--; return; }
        if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return;
        if (!bot.player.currentScreenHandler.getCursorStack().isEmpty()) return;
        if (bot.breaker.isBreaking()) return;

        boolean done = equipArmor(bot)
                || place(bot, WEAPON, this::weaponScore)
                || place(bot, PICKAXE, s -> toolScore(s, "_pickaxe", Blocks.STONE.getDefaultState()))
                || place(bot, AXE, s -> toolScore(s, "_axe", Blocks.OAK_LOG.getDefaultState()))
                || place(bot, SHOVEL, s -> toolScore(s, "_shovel", Blocks.DIRT.getDefaultState()))
                || place(bot, FOOD, this::foodScore)
                || equipShield(bot);
        if (done) cooldown = 10;
    }

    // ---------- oceny przedmiotów ----------

    private static double attribute(ItemStack s, EquipmentSlot slot, Object wanted) {
        AttributeModifiersComponent mods = s.getOrDefault(DataComponentTypes.ATTRIBUTE_MODIFIERS,
                AttributeModifiersComponent.DEFAULT);
        double[] sum = {0};
        mods.applyModifiers(slot, (attr, mod) -> { if (attr.equals(wanted)) sum[0] += mod.value(); });
        return sum[0];
    }

    private static boolean nearlyBroken(ItemStack s) {
        return s.isDamageable() && s.getMaxDamage() - s.getDamage() <= 5;
    }

    private double weaponScore(ItemStack s) {
        if (s.isEmpty() || nearlyBroken(s)) return 0;
        double damage = attribute(s, EquipmentSlot.MAINHAND, EntityAttributes.ATTACK_DAMAGE);
        if (damage <= 0) return 0;
        double speed = 4 + attribute(s, EquipmentSlot.MAINHAND, EntityAttributes.ATTACK_SPEED);
        int sharp = sharpness(s);
        if (sharp > 0) damage += 0.5 * sharp + 0.5; // tyle Sharpness dodaje w grze
        // Inne zaklęcia tylko rozstrzygają między bronią o tych samych obrażeniach
        return (1 + damage) * Math.min(speed, 2) + s.getEnchantments().getSize() * 0.01;
    }

    private static int sharpness(ItemStack s) {
        for (var e : s.getEnchantments().getEnchantmentEntries()) {
            if (e.getKey().matchesKey(Enchantments.SHARPNESS)) return e.getIntValue();
        }
        return 0;
    }

    private double toolScore(ItemStack s, String suffix, BlockState sample) {
        if (s.isEmpty() || nearlyBroken(s)) return 0;
        if (!Registries.ITEM.getId(s.getItem()).getPath().endsWith(suffix)) return 0;
        return s.getMiningSpeedMultiplier(sample) + s.getEnchantments().getSize() * 0.3;
    }

    private double foodScore(ItemStack s) {
        FoodComponent food = s.get(DataComponentTypes.FOOD);
        if (food == null || BAD_FOOD.contains(s.getItem())) return 0;
        // Złote jabłka oszczędzamy na niskie HP
        if (s.isOf(Items.GOLDEN_APPLE) || s.isOf(Items.ENCHANTED_GOLDEN_APPLE)) return 0.5;
        return food.nutrition();
    }

    private double healScore(ItemStack s) {
        if (s.isOf(Items.ENCHANTED_GOLDEN_APPLE)) return 2;
        if (s.isOf(Items.GOLDEN_APPLE)) return 3;
        if (!s.isOf(Items.POTION)) return 0; // tylko mikstury do picia
        PotionContentsComponent potion = s.get(DataComponentTypes.POTION_CONTENTS);
        if (potion == null) return 0;
        double score = 0;
        for (StatusEffectInstance e : potion.getEffects()) {
            if (e.getEffectType().equals(StatusEffects.INSTANT_DAMAGE)
                    || e.getEffectType().equals(StatusEffects.POISON)) return 0;
            if (e.getEffectType().equals(StatusEffects.INSTANT_HEALTH)) score = 5;
            else if (e.getEffectType().equals(StatusEffects.REGENERATION)) score = Math.max(score, 4);
        }
        return score;
    }

    // ---------- wyszukiwanie i przenoszenie ----------

    private static int best(PlayerInventory inv, ToDoubleFunction<ItemStack> score) {
        int slot = -1;
        double top = 0;
        for (int i = 0; i < 36; i++) {
            double v = score.applyAsDouble(inv.getStack(i));
            if (v > top) { top = v; slot = i; }
        }
        return slot;
    }

    private static int screenSlot(int invIndex) {
        return invIndex < 9 ? 36 + invIndex : invIndex;
    }

    private static void swap(BotController bot, int screenSlot, int button) {
        bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, screenSlot, button,
                SlotActionType.SWAP, bot.player);
    }

    private boolean place(BotController bot, int hotbar, ToDoubleFunction<ItemStack> score) {
        PlayerInventory inv = bot.player.getInventory();
        int from = best(inv, score);
        // from < hotbar: przedmiot służy już w ważniejszym slocie (inaczej krążyłby w kółko)
        if (from < 0 || from <= hotbar) return false;
        if (score.applyAsDouble(inv.getStack(hotbar)) >= score.applyAsDouble(inv.getStack(from))) return false;
        swap(bot, screenSlot(from), hotbar);
        return true;
    }

    private boolean equipArmor(BotController bot) {
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < slots.length; i++) {
            EquipmentSlot slot = slots[i];
            ItemStack worn = bot.player.playerScreenHandler.getSlot(5 + i).getStack();
            if (worn.isOf(Items.ELYTRA)) continue;
            ToDoubleFunction<ItemStack> score = s -> {
                EquippableComponent eq = s.get(DataComponentTypes.EQUIPPABLE);
                if (eq == null || eq.slot() != slot || nearlyBroken(s)) return 0;
                double armor = attribute(s, slot, EntityAttributes.ARMOR);
                return armor <= 0 ? 0 : armor + 0.5 * attribute(s, slot, EntityAttributes.ARMOR_TOUGHNESS)
                        + 0.2 * s.getEnchantments().getSize();
            };
            int from = best(bot.player.getInventory(), score);
            if (from < 0 || score.applyAsDouble(bot.player.getInventory().getStack(from))
                    <= score.applyAsDouble(worn)) continue;
            // Trzy zamiany przez slot 8 paska; na końcu pasek wraca do porządku
            swap(bot, screenSlot(from), 8);
            swap(bot, 5 + i, 8);
            swap(bot, screenSlot(from), 8);
            return true;
        }
        return false;
    }

    private boolean equipShield(BotController bot) {
        ItemStack off = bot.player.getOffHandStack();
        if (off.isOf(Items.SHIELD) || off.isOf(Items.TOTEM_OF_UNDYING)) return false; // totemu nie zdejmujemy
        int from = best(bot.player.getInventory(), s -> s.isOf(Items.SHIELD) && !nearlyBroken(s) ? 1 : 0);
        if (from < 0) return false;
        swap(bot, screenSlot(from), OFFHAND_BUTTON);
        return true;
    }

    private int totemDelay;
    private long airUntil;

    /** Widoczny gracz w powietrzu, wyraźnie wyżej: może spaść na nas z maczugą. */
    private boolean airThreat(BotController bot) {
        long now = bot.world.getTime();
        // 1,5 kratki to więcej niż zwykły skok, więc skakanie w walce nas nie myli
        if (bot.sensors.threat instanceof net.minecraft.entity.player.PlayerEntity p && !p.isOnGround()
                && !p.isTouchingWater() && !p.isClimbing() && p.getY() - bot.player.getY() > 1.5
                && bot.player.distanceTo(p) < 24) airUntil = now + 15;
        return airUntil > now && airUntil - now <= 15;
    }

    /** Niskie życie albo przeciwnik nad nami: totem do drugiej ręki. Potem wraca tarcza. */
    public void totem(BotController bot) {
        boolean air = airThreat(bot);
        if (totemDelay > 0) { totemDelay--; return; }
        if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return;
        float hp = bot.player.getHealth();
        ItemStack off = bot.player.getOffHandStack();
        Item wanted;
        if ((hp <= 8 || air) && !off.isOf(Items.TOTEM_OF_UNDYING)) wanted = Items.TOTEM_OF_UNDYING;
        else if (!air && hp >= 14 && off.isOf(Items.TOTEM_OF_UNDYING)) wanted = Items.SHIELD;
        else return;
        int from = best(bot.player.getInventory(), s -> s.isOf(wanted) ? 1 : 0);
        if (from < 0) return;
        swap(bot, screenSlot(from), OFFHAND_BUTTON);
        totemDelay = 4;
    }

    // ---------- wybór na żądanie ----------

    public void selectWeapon(BotController bot) {
        PlayerInventory inv = bot.player.getInventory();
        if (selectPreferred(bot)) return;
        // Najpierw najlepsza broń z paska; przy remisie zawsze ta bardziej po lewej
        int slot = -1;
        double top = 0;
        for (int i = 0; i < 9; i++) {
            double v = weaponScore(inv.getStack(i));
            if (v > top) { top = v; slot = i; }
        }
        if (slot < 0) slot = best(inv, this::weaponScore); // na pasku nic: szukamy w plecaku
        if (slot >= 9 && bot.player.currentScreenHandler == bot.player.playerScreenHandler) {
            swap(bot, screenSlot(slot), WEAPON); // broń leżała w plecaku
            slot = WEAPON;
        }
        if (slot >= 0 && slot < 9) { inv.setSelectedSlot(slot); return; }
        // Brak broni: nie zostajemy z łukiem w ręce, bijemy czymkolwiek innym
        ItemStack held = bot.player.getMainHandStack();
        if (!held.isOf(Items.BOW) && !held.isOf(Items.CROSSBOW)) return;
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getStack(i);
            if (!s.isOf(Items.BOW) && !s.isOf(Items.CROSSBOW)) { inv.setSelectedSlot(i); return; }
        }
    }

    private static final int SPECIAL = 5; // slot dla maczugi/włóczni z plecaka

    /** Maczuga lub włócznia wybrana przez ./aibron. Gdy jej brak, zostaje zwykła broń. */
    private boolean selectPreferred(BotController bot) {
        if (bot.config.weapon == BotConfig.Weapon.AUTO) return false;
        boolean mace = bot.config.weapon == BotConfig.Weapon.MACE;
        PlayerInventory inv = bot.player.getInventory();
        int slot = best(inv, s -> !nearlyBroken(s) && (mace ? s.isOf(Items.MACE)
                : s.contains(DataComponentTypes.PIERCING_WEAPON)) ? 1 + s.getEnchantments().getSize() : 0);
        if (slot < 0) return false;
        if (slot >= 9) {
            if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return false;
            swap(bot, screenSlot(slot), SPECIAL);
            slot = SPECIAL;
        }
        inv.setSelectedSlot(slot);
        return true;
    }

    public void selectTool(BotController bot, BlockState state) {
        PlayerInventory inv = bot.player.getInventory();
        int slot = best(inv, s -> {
            if (nearlyBroken(s)) return 0;
            double v = s.getMiningSpeedMultiplier(state);
            if (state.isToolRequired() && s.isSuitableFor(state)) v += 100;
            return s.isEmpty() || v <= 1 ? 0 : v; // nie zużywamy miecza na ziemię
        });
        if (slot < 0) return;
        if (slot < 9) inv.setSelectedSlot(slot);
        else if (bot.player.currentScreenHandler == bot.player.playerScreenHandler) {
            swap(bot, screenSlot(slot), PICKAXE);
            cooldown = 40;
            inv.setSelectedSlot(PICKAXE);
        }
    }

    public boolean hasFood(BotController bot) { return best(bot.player.getInventory(), this::foodScore) >= 0; }
    public boolean hasHeal(BotController bot) { return best(bot.player.getInventory(), this::healScore) >= 0; }

    /** Bierze do ręki jedzenie lub przedmiot leczący. */
    public boolean selectConsumable(BotController bot, boolean healing) {
        PlayerInventory inv = bot.player.getInventory();
        int slot = best(inv, healing ? this::healScore : this::foodScore);
        if (healing && bot.config.pvp) { // w PvP najpierw złote jabłka
            int apple = best(inv, s -> s.isOf(Items.GOLDEN_APPLE) ? 2 : s.isOf(Items.ENCHANTED_GOLDEN_APPLE) ? 1 : 0);
            if (apple >= 0) slot = apple;
        }
        if (slot < 0) return false;
        if (slot >= 9) {
            if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return false;
            swap(bot, screenSlot(slot), FOOD);
            slot = FOOD;
        }
        inv.setSelectedSlot(slot);
        return true;
    }
}
