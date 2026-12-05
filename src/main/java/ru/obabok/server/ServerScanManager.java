package ru.obabok.server;

import net.minecraft.core.BlockBox;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import ru.obabok.common.model.BlockArea;
import ru.obabok.common.model.JobInfo;
import ru.obabok.common.model.Whitelist;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

public class ServerScanManager {
    private static final ServerScanManager INSTANCE = new ServerScanManager();
    private final ArrayList<FastScanJob> jobs = new ArrayList<>();
    public static ServerScanManager getInstance() {
        return INSTANCE;
    }

    public String startJob(ServerPlayer player, long jobId, BlockArea range, String whitelistName, Whitelist whitelist, String sharedName) {
        if(jobs.size() >= ServerScanConfig.getMaxScansTotal()) {
            return "The maximum number of scans has been reached /scanset maxScansTotal x";
        }
        int perPlayerScanLimit = 0;
        for (int i = 0; i < jobs.size(); i++) {
            if(jobs.get(i).getJobId() == jobId){
                return "Job id is already exist";
            }
            if(player.getUUID().equals(jobs.get(i).getOwner().getUUID())){
                if(Objects.equals(jobs.get(i).getSharedName(), sharedName)) {
                    jobs.get(i).stop("Restarted", false);
                    deleteJob(i);
                } else {
                    perPlayerScanLimit++;
                }
            }
        }
        if(perPlayerScanLimit >= ServerScanConfig.getMaxScansPerPlayer()) {
            return "The maximum number of scans for a single player has been reached /scanset maxScansPerPlayer x";
        }
        jobs.add(new FastScanJob(player, jobId, range, whitelist, sharedName, whitelistName));
        return "";
    }

    public void stopJob(ServerPlayer player, long jobId, String cause){
        for (int i = 0; i < jobs.size(); i++) {
            FastScanJob job = jobs.get(i);

            if (job.getOwner().getUUID().equals(player.getUUID()) && job.getJobId() == jobId) {
                job.stop(cause, true);
                deleteJob(i);
                return;
            }
        }
    }

    public void stopOPJob(long jobId){
        for (int i = 0; i < jobs.size(); i++) {
            FastScanJob job = jobs.get(i);
            if (job.getJobId() == jobId) {
                job.stop("The Admin said so", true);
                deleteJob(i);
                return;
            }
        }
    }

    public void onBlockStateChange(ServerLevel world, BlockPos pos, BlockState oldState, BlockState newState){
        for (int i = 0; i < jobs.size(); i++) {
            jobs.get(i).onBlockStateChange(world, pos, oldState, newState);
        }
    }

    public ArrayList<JobInfo> getJobs(){
        ArrayList<JobInfo> jobInfos = new ArrayList<>(jobs.size());
        for (int i = 0; i < jobs.size(); i++) {
            jobInfos.add(jobs.get(i).getInfo());
        }
        return jobInfos;
    }

    public Map<Block, Integer> getMaterialList(long jobId){
        for (int i = 0; i < jobs.size(); i++) {
            if (jobs.get(i).getJobId() == jobId) {
                return jobs.get(i).getMaterialList();
            }
        }
        return null;
    }

    public JobInfo getJobInfo(long jobId){
        for (int i = 0; i < jobs.size(); i++) {
            if (jobs.get(i).getJobId() == jobId) {
                return jobs.get(i).getInfo();
            }
        }
        return null;
    }

    public String subscribe(ServerPlayer player, long jobId){
        for (int i = 0; i < jobs.size(); i++) {
            FastScanJob job = jobs.get(i);
            if (job.getJobId() == jobId) {
                if(!job.getWorld().dimension().identifier().equals(player.level().dimension().identifier())){
                    return "[wrong world] jobWorld: " + job.getWorld().dimension().identifier() + " ServerWorld: " + player.level().dimension().identifier();
                }
                job.subscribe(player);
                return null;
            }
        }
        return "wrong job id";
    }

    public void unsubscribe(ServerPlayer player, long jobId){
        for (int i = 0; i < jobs.size(); i++) {
            if (jobs.get(i).getJobId() == jobId) {
                jobs.get(i).unsubscribe(player);
                return;
            }
        }
    }

    private void deleteJob(int id){
        jobs.set(id, jobs.getLast());
        jobs.removeLast();
    }

    public void tick() {
        for (int i = jobs.size() - 1; i >= 0; i--) {
            FastScanJob job = jobs.get(i);
            job.tick();

            if (job.isFullComplete()) {
                deleteJob(i);
            }
        }
    }
}
