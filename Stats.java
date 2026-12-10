package de.donutmod.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** /stats [Spieler]: Tode, Kills, Geld, gebaute und abgebaute Bloecke, Spielzeit. Gilt pro Welt. */
public final class Stats {
    private Stats() {}

    static final class P { long deaths, kills, placed, broken, playSeconds; }

    static Map<String, P> DATA = new HashMap<>();
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static Path file() { return DonutMod.worldDir().resolve("donutmod-stats.json"); }

    static P of(UUID u) { return DATA.computeIfAbsent(u.toString(), k -> new P()); }

    static void load() {
        DATA = new HashMap<>();
        try {
            if (!Files.exists(file())) return;
            Map<String, P> m = GSON.fromJson(Files.readString(file()), new TypeToken<Map<String, P>>() {}.getType());
            if (m != null) DATA = m;
        } catch (Exception e) { System.err.println("[DonutMod] Stats laden fehlgeschlagen: " + e); }
    }

    static void save() {
        try { DonutMod.writeSafe(file(), GSON.toJson(DATA)); }
        catch (Exception e) { System.err.println("[DonutMod] Stats speichern fehlgeschlagen: " + e); }
    }

    /** Ein Block-Platzierungsversuch, der einen Tick spaeter geprueft wird. */
    static final class Try {
        final UUID who; final Level level; final BlockPos pos; final Block block; final boolean wasSame; int age = 0;
        Try(UUID who, Level level, BlockPos pos, Block block, boolean wasSame) {
            this.who = who; this.level = level; this.pos = pos; this.block = block; this.wasSame = wasSame;
        }
    }
    static final List<Try> TRIES = new ArrayList<>();

    static void register(DonutMod m) {
        // Abgebaute Bloecke
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!world.isClientSide() && player instanceof ServerPlayer) of(player.getUUID()).broken++;
        });

        // Gebaute Bloecke: beim Rechtsklick mit einem Block merken, einen Tick spaeter pruefen ob er dort steht
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClientSide() || !(player instanceof ServerPlayer)) return InteractionResult.PASS;
            if (!(player.getItemInHand(hand).getItem() instanceof BlockItem bi)) return InteractionResult.PASS;
            BlockPos clicked = hit.getBlockPos();
            BlockPos target = world.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(hit.getDirection());
            boolean same = world.getBlockState(target).getBlock() == bi.getBlock();
            TRIES.add(new Try(player.getUUID(), world, target, bi.getBlock(), same));
            return InteractionResult.PASS;
        });

        // Tode und Kills
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof ServerPlayer victim)) return;
            of(victim.getUUID()).deaths++;
            if (source.getEntity() instanceof ServerPlayer killer && killer != victim) {
                of(killer.getUUID()).kills++;
                payKillMoney(m, killer, victim);
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (Iterator<Try> it = TRIES.iterator(); it.hasNext(); ) {
                Try t = it.next();
                if (++t.age < 1) continue;
                BlockState now = t.level.getBlockState(t.pos);
                if (!t.wasSame && now.getBlock() == t.block) of(t.who).placed++;
                it.remove();
            }
            if (server.getTickCount() % 20 == 0)
                for (ServerPlayer p : server.getPlayerList().getPlayers()) of(p.getUUID()).playSeconds++;
        });

        CommandRegistrationCallback.EVENT.register((d, ctx, env) -> d.register(Commands.literal("stats")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    return DonutMod.msg(c, show(m, p.getUUID(), p.getName().getString()));
                })
                .then(Commands.argument("spieler", StringArgumentType.word())
                        .suggests((cc, sb) -> SharedSuggestionProvider.suggest(m.names.values(), sb))
                        .executes(c -> {
                            String n = StringArgumentType.getString(c, "spieler");
                            UUID u = m.uuidOfName(n);
                            if (u == null) return DonutMod.msg(c, "§cSpieler unbekannt: " + n);
                            return DonutMod.msg(c, show(m, u, m.playerName(u)));
                        }))));
    }

    /** Gleiches Opfer vom gleichen Killer: nur alle 5 Minuten Kill-Geld (gegen Abusen). */
    static final Map<String, Long> KILL_CD = new HashMap<>();

    static void payKillMoney(DonutMod m, ServerPlayer killer, ServerPlayer victim) {
        if (!Settings.D.killMoney) return;
        String key = killer.getUUID() + ">" + victim.getUUID();
        long now = System.currentTimeMillis();
        Long last = KILL_CD.get(key);
        if (last != null && now - last < 300_000L) return;
        long amount = m.eco.get(victim.getUUID()) * Settings.D.killPercent / 100;
        if (amount <= 0 || !m.eco.take(victim.getUUID(), amount)) return;
        KILL_CD.put(key, now);
        m.eco.add(killer.getUUID(), amount);
        Gui.say(killer, "§aKill-Geld: +$" + DonutMod.fmt(amount) + " §7(" + Settings.D.killPercent + " % von " + victim.getName().getString() + ")");
        Gui.say(victim, "§cKill-Geld: -$" + DonutMod.fmt(amount) + " §7(" + Settings.D.killPercent + " % an " + killer.getName().getString() + ")");
    }

    static String time(long s) {
        long d = s / 86400, h = s % 86400 / 3600, min = s % 3600 / 60;
        if (d > 0) return d + "d " + h + "h " + min + "m";
        return h + "h " + min + "m";
    }

    static String show(DonutMod m, UUID u, String name) {
        P s = DATA.getOrDefault(u.toString(), new P());
        long money = m.eco.get(u);
        String kd = String.format(Locale.ROOT, "%.2f", s.deaths == 0 ? (double) s.kills : (double) s.kills / s.deaths);
        return "§6§lStats von " + name
                + "\n§7Tode: §f" + DonutMod.fmt(s.deaths)
                + "\n§7Kills: §f" + DonutMod.fmt(s.kills) + " §8(K/D " + kd + ")"
                + "\n§7Geld: §a$" + DonutMod.fmtShort(money) + " §8($" + DonutMod.fmt(money) + ")"
                + "\n§7Gebaute Blöcke: §f" + DonutMod.fmt(s.placed)
                + "\n§7Abgebaute Blöcke: §f" + DonutMod.fmt(s.broken)
                + "\n§7Spielzeit: §f" + time(s.playSeconds);
    }
}
