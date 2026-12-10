package de.donutmod.fabric;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * /rtp [overworld|nether|end]: sofort an einen zufaelligen, sicheren Ort.
 * Funktioniert aus jeder Dimension; ohne Angabe geht es in die Oberwelt.
 */
public final class Rtp {
    private Rtp() {}
    static final int RADIUS = 8000;          // Oberwelt
    static final int NETHER_RADIUS = 2000;   // Nether
    static final int END_MIN = 1200, END_MAX = 3500;   // aeussere End-Inseln

    static void register() {
        CommandRegistrationCallback.EVENT.register((d, ctx, env) ->
                d.register(Commands.literal("rtp")
                        .executes(c -> go(c.getSource().getPlayerOrException(), "overworld"))
                        .then(Commands.literal("overworld").executes(c -> go(c.getSource().getPlayerOrException(), "overworld")))
                        .then(Commands.literal("nether").executes(c -> go(c.getSource().getPlayerOrException(), "nether")))
                        .then(Commands.literal("end").executes(c -> go(c.getSource().getPlayerOrException(), "end")))));
    }

    static boolean badFloor(BlockState below) {
        return !below.getFluidState().isEmpty() || below.is(Blocks.CACTUS) || below.is(Blocks.MAGMA_BLOCK)
                || below.is(Blocks.FIRE) || below.is(Blocks.SOUL_FIRE) || below.is(Blocks.CAMPFIRE)
                || below.is(Blocks.SOUL_CAMPFIRE) || below.is(Blocks.SWEET_BERRY_BUSH) || below.is(Blocks.CHORUS_PLANT);
    }

    static boolean nearFluid(ServerLevel level, BlockPos feet) {
        Direction[] h = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        for (Direction d : h)
            for (int dy = -1; dy <= 1; dy++)
                if (!level.getFluidState(feet.relative(d).above(dy)).isEmpty()) return true;
        return false;
    }

    static int go(ServerPlayer p, String which) {
        DonutMod m = DonutMod.INSTANCE;
        ResourceKey<Level> key = which.equals("nether") ? Level.NETHER : which.equals("end") ? Level.END : Level.OVERWORLD;
        String dimName = which.equals("nether") ? "minecraft:the_nether" : which.equals("end") ? "minecraft:the_end" : "minecraft:overworld";
        ServerLevel level = m.srv.getLevel(key);
        if (level == null) { Gui.say(p, "§cDiese Dimension ist nicht verfügbar."); return 0; }
        Gui.say(p, "§7Suche einen sicheren Ort ...");

        int[] spot = switch (which) {
            case "nether" -> findNether(level);
            case "end" -> findEnd(level);
            default -> findOverworld(level);
        };
        if (spot == null) { Gui.say(p, "§cKeinen sicheren Ort gefunden, versuch es nochmal."); return 0; }
        Homes.tpRaw(p, dimName, spot[0] + 0.5, spot[1], spot[2] + 0.5, p.getYRot(), 0f);
        String name = which.equals("nether") ? "Nether" : which.equals("end") ? "End" : "Oberwelt";
        Gui.say(p, "§aZufällig teleportiert (" + name + ") nach §f" + spot[0] + " " + spot[1] + " " + spot[2] + "§a.");
        return 1;
    }

    static int[] findOverworld(ServerLevel level) {
        for (int tries = 0; tries < 25; tries++) {
            int x = DonutMod.RND.nextInt(2 * RADIUS + 1) - RADIUS;
            int z = DonutMod.RND.nextInt(2 * RADIUS + 1) - RADIUS;
            int[] r = surface(level, x, z, 50);
            if (r != null) return r;
        }
        return null;
    }

    /** Oberflaeche (Heightmap) pruefen: y ueber minY, kein Fluessigkeits-/Schadensblock darunter. */
    static int[] surface(ServerLevel level, int x, int z, int minY) {
        level.getChunk(x >> 4, z >> 4);   // laedt den Chunk
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos feet = new BlockPos(x, y, z);
        BlockState below = level.getBlockState(feet.below());
        BlockState at = level.getBlockState(feet);
        if (y < minY || badFloor(below) || !at.getFluidState().isEmpty()) return null;
        return new int[]{x, y, z};
    }

    static int[] findNether(ServerLevel level) {
        for (int tries = 0; tries < 40; tries++) {
            int x = DonutMod.RND.nextInt(2 * NETHER_RADIUS + 1) - NETHER_RADIUS;
            int z = DonutMod.RND.nextInt(2 * NETHER_RADIUS + 1) - NETHER_RADIUS;
            level.getChunk(x >> 4, z >> 4);
            // von oben (unter dem Bedrock-Dach) nach unten: erste Luft-Hoehle mit festem Boden
            for (int y = 120; y > 33; y--) {
                BlockPos pos = new BlockPos(x, y, z);
                BlockState at = level.getBlockState(pos);
                BlockState above = level.getBlockState(pos.above());
                BlockState below = level.getBlockState(pos.below());
                if (!at.isAir() || !above.isAir()) continue;
                if (!below.isFaceSturdy(level, pos.below(), Direction.UP) || badFloor(below)) continue;
                if (nearFluid(level, pos)) continue;
                return new int[]{x, y, z};
            }
        }
        return null;
    }

    static int[] findEnd(ServerLevel level) {
        // 1) aeussere Inseln: zufaellige Punkte im Ring, nur wenn dort wirklich Land ist
        for (int tries = 0; tries < 40; tries++) {
            double ang = DonutMod.RND.nextDouble() * Math.PI * 2;
            double rad = END_MIN + DonutMod.RND.nextDouble() * (END_MAX - END_MIN);
            int x = (int) Math.round(Math.cos(ang) * rad), z = (int) Math.round(Math.sin(ang) * rad);
            int[] r = surface(level, x, z, 20);
            if (r != null) return r;
        }
        // 2) sonst die Hauptinsel
        for (int tries = 0; tries < 25; tries++) {
            int x = DonutMod.RND.nextInt(121) - 60, z = DonutMod.RND.nextInt(121) - 60;
            int[] r = surface(level, x, z, 20);
            if (r != null) return r;
        }
        return null;
    }
}
