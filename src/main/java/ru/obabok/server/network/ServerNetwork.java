package ru.obabok.server.network;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockBox;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import ru.obabok.common.NetworkPackets;
import ru.obabok.common.References;
import ru.obabok.common.model.BlockArea;
import ru.obabok.common.model.JobInfo;
import ru.obabok.common.model.Whitelist;
import ru.obabok.common.network.c2s.*;
import ru.obabok.common.network.s2c.*;
import ru.obabok.common.serializers.WhitelistCodec;
import ru.obabok.server.ServerScanConfig;
import ru.obabok.server.ServerScanManager;

import java.util.Map;
import java.util.Objects;


public class ServerNetwork {

    public static void register(){
        NetworkPackets.registerPayloads();

        ServerPlayConnectionEvents.JOIN.register((serverPlayNetworkHandler, packetSender, minecraftServer) -> {
            if(FabricLoader.getInstance().getModContainer(References.MOD_ID).isPresent()){
                packetSender.sendPacket(new ServerVersionPayload(FabricLoader.getInstance().getModContainer(References.MOD_ID).get().getMetadata().getVersion().getFriendlyString()));
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(ScanStopPayload.ID, (payload, context) -> {
            ServerPlayer player = context.player();
            if(player.permissions().hasPermission(Permissions.COMMANDS_MODERATOR)){
                ServerScanManager.getInstance().stopOPJob(payload.jobId());
            }else {
                ServerScanManager.getInstance().stopJob(player, payload.jobId(), payload.cause());
            }

            //new
            ServerPlayNetworking.send(player, new ScanListResponsePayload(ServerScanManager.getInstance().getJobs()));
            //SharedScanManager.getInstance().stopSubscription(context.player(), payload.jobId());
        });

        ServerPlayNetworking.registerGlobalReceiver(ScanStartPayload.ID, (payload, context) -> {
            ServerPlayer player = context.player();
            handleStart(player, payload);
        });



        ServerPlayNetworking.registerGlobalReceiver(ScanListRequestPayload.ID, (payload, context) -> {
            ServerPlayer player = context.player();
            ServerPlayNetworking.send(player, new ScanListResponsePayload(ServerScanManager.getInstance().getJobs()));
            ServerPlayNetworking.send(player, new DebugInfoPayload(SendQueue.getQueueSize()));
        });

        ServerPlayNetworking.registerGlobalReceiver(ScanSubscribePayload.ID, (payload, context) -> {
            ServerPlayer player = context.player();
            String reason = ServerScanManager.getInstance().subscribe(player, payload.jobId());
            if (reason != null) {
                ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), reason));
                return;
            }
            JobInfo info = ServerScanManager.getInstance().getJobInfo(payload.jobId());
            if (info == null) {
                ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), "Shared scan not found"));
                return;
            }
            long totalChunks = info.totalChunks();
            ServerPlayNetworking.send(player, new ScanAcceptedPayload(payload.jobId(), totalChunks));
        });

        ServerPlayNetworking.registerGlobalReceiver(ScanUnsubscribePayload.ID, (payload, context) -> {
            ServerPlayer player = context.player();
            ServerScanManager.getInstance().unsubscribe(player, payload.jobId());
            ServerPlayNetworking.send(player, new ScanFullCompletedPayload(payload.jobId(), "Unsubscribed", false));
        });

        ServerPlayNetworking.registerGlobalReceiver(MaterialListRequestPayload.ID, (payload, context) -> {
            ServerPlayer player = context.player();
            Map<Block, Integer> list = ServerScanManager.getInstance().getMaterialList(payload.jobId());
            ServerPlayNetworking.send(player, new MaterialListResponsePayload(payload.jobId(), Objects.requireNonNullElseGet(list, Map::of)));
        });
    }

    private static void handleStart(ServerPlayer player, ScanStartPayload payload) {
        Whitelist whitelist = WhitelistCodec.fromJson(payload.whitelistJson());
        if (whitelist == null) {
            ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), "Whitelist is empty or too big (/scanset maxWhitelistLength)"));
            return;
        }
        BlockArea range = payload.range();
        if (range.size() > ServerScanConfig.getMaxAreasPerScan()) {
            ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), "Too many areas. /scanset maxAreasPerScan x"));
            return;
        }
        long totalChunks = getTotalChunks(range, ServerScanConfig.getMaxRange());
        if (totalChunks == 0) {
            ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), "Invalid area"));
            return;
        } else if (totalChunks < 0) {
            ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), "Too large. /scanset maxRange x (in blocks)"));
            return;
        }

        if (!payload.shareName().isEmpty() && !payload.whitelistName().isEmpty()) {
            String start = ServerScanManager.getInstance().startJob(player, payload.jobId(), range, payload.whitelistName(), whitelist, payload.shareName());
            if(!start.isEmpty()) {
                ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), start));
                return;
            }
        } else {
            ServerPlayNetworking.send(player, new ScanRejectedPayload(payload.jobId(), "Share name / whitelist name is empty"));
            return;
        }
        ServerPlayNetworking.send(player, new ScanAcceptedPayload(payload.jobId(), totalChunks));
    }

    private static long getTotalChunks(BlockArea area, int maxRange) {
        if (area == null || area.getBoxes().isEmpty()) return 0;

        long maxSummaryChunks = ((long) maxRange / 16 + 1) * ((long) maxRange / 16 + 1);
        LongOpenHashSet uniqueChunks = new LongOpenHashSet();
        for (int i = 0; i < area.size(); i++) {
            int startX = area.getArea(i).min().getX();
            int startZ = area.getArea(i).min().getZ();
            int endX = area.getArea(i).max().getX();
            int endZ = area.getArea(i).max().getZ();

            long diffX = (long) endX - startX;
            long diffZ = (long) endZ - startZ;
            if (diffX > maxRange || diffZ > maxRange) {
                return -1; //limit for each area
            }

            int startChunkX = startX >> 4;
            int startChunkZ = startZ >> 4;
            int endChunkX = endX >> 4;
            int endChunkZ = endZ >> 4;

            long chunkSpanX = (long) endChunkX - startChunkX + 1;
            long chunkSpanZ = (long) endChunkZ - startChunkZ + 1;
            if (chunkSpanX <= 0 || chunkSpanZ <= 0) {
                return -1; // invalid coordinates
            }

            for (int cx = startChunkX; cx <= endChunkX; cx++) {
                for (int cz = startChunkZ; cz <= endChunkZ; cz++) {
                    uniqueChunks.add(ChunkPos.asLong(cx, cz));
                }
            }
            if (uniqueChunks.size() > maxSummaryChunks) {
                return -1; // too large summary
            }
        }

        return uniqueChunks.size();
    }
}
