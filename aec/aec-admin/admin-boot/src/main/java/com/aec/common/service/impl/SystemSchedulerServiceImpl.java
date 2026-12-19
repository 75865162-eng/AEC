package com.aec.common.service.impl;


import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Set;

import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.aec.common.mapper.QuartzTaskLogMapper;
import com.aec.common.mapper.QuartzTaskMapper;
import com.aec.common.pojo.entity.QuartzJobsVO;
import com.aec.common.pojo.entity.QuartzTask;
import com.aec.common.pojo.entity.QuartzTaskLog;
import com.aec.common.service.SystemSchedulerService;
import com.aec.util.SpringUtil;
import lombok.extern.slf4j.Slf4j;

import cn.hutool.core.util.StrUtil;

import org.springframework.beans.factory.annotation.Value;

@Slf4j
@Service
public class SystemSchedulerServiceImpl implements SystemSchedulerService {
    @Autowired
    SchedulerFactoryBeanWithShutdownDelay schedulerFactory;
    @Autowired
    QuartzTaskMapper quartzTaskMapper;
    @Value("${service.name}")
    private String name;
    
    @Override
    public boolean addScheduler(QuartzTask quartzTask) {
        try {
        	Scheduler scheduler = schedulerFactory.getScheduler();
            JobDetail jobDetail = buildJod(quartzTask);
            CronScheduleBuilder scheduleBuilder = CronScheduleBuilder.cronSchedule(quartzTask.getCron()).withMisfireHandlingInstructionFireAndProceed();
            // 构建触发器trigger
            Trigger trigger = TriggerBuilder.newTrigger()
                    .withIdentity(quartzTask.getName(), quartzTask.getFgroup())//设置一个触发器标识,这里设置了跟JobDetail使用一样的命名以及分组
                    .forJob(jobDetail)//绑定trigger到jobdetail
                    .withSchedule(scheduleBuilder)
                    .withPriority(quartzTask.getPriority())
                    .build();
            scheduler.scheduleJob(jobDetail, trigger);
            return true;
        } catch (SchedulerException e) {
            e.printStackTrace();
            return false;
        }
    }
 
    public void saveQuartzTask(QuartzTask quartzTask) {
        if(StrUtil.isNotBlank(quartzTask.getId())) {
            quartzTaskMapper.updateById(quartzTask);
        }else{
            quartzTask.setCreatedate(new Date());
            quartzTaskMapper.insert(quartzTask);
        }
    }
    private static JobDetail buildJod(QuartzTask quartzTask) {
    	JobKey jobKey = JobKey.jobKey(quartzTask.getName(), quartzTask.getFgroup());
        JobDataMap jobDataMap = new JobDataMap();
        jobDataMap.put("id", quartzTask.getId());
        jobDataMap.put("name", quartzTask.getName());
        jobDataMap.put("fgroup", quartzTask.getFgroup());
        jobDataMap.put("jobPath", quartzTask.getPath());
        jobDataMap.put("parameter", quartzTask.getParameter());
        jobDataMap.put("description", quartzTask.getDescription());
        jobDataMap.put("bean", quartzTask.getBean());
        jobDataMap.put("method", quartzTask.getMethod());
        jobDataMap.put("createTime", System.currentTimeMillis());
        return JobBuilder.newJob(QuartzTaskFactory.class)
                .withIdentity(jobKey)
                .withDescription(quartzTask.getDescription())
                .storeDurably()
                .requestRecovery(false)
                .setJobData(jobDataMap)
                .build();
    }
  
   /**
    * 启动/手动刷新时对账调度器任务。
    *
    * <p>历史实现为 deleteAllTask()+insertTask()：先清空调度器再全量注册。
    * 该模式有两个致命缺陷：
    * <ol>
    *   <li>insertTask 用 target=service.name 过滤，而同步类任务 target='#'，
    *       导致清空后一条都注册不回来（调度器最终 0 任务）；</li>
    *   <li>多个 admin 实例并发启动时，A 清空→注册与 B 清空→注册互相踩踏，
    *       后启动者会把前者刚注册的任务删掉。</li>
    * </ol>
    * 现改为幂等对账：先补齐缺失/更新 cron，再清理调度器中已不属于启用清单的陈旧任务。
    * 全程不整表清空，重复调用安全，可安全用于部署后自愈与多实例场景。
    */
   public void refreshTask() {
	   insertTask();
	   removeStaleTasks();
   }

   /** 兼容旧调用方：语义改为“按当前启用清单对账移除陈旧任务”，不再整表清空。 */
   public void deleteAllTask() {
	   removeStaleTasks();
   }

   /**
    * 清理调度器中已不在启用任务清单里的陈旧任务。
    * 只删“调度器有、但 DB 启用清单里没有”的任务；保留清单内的任务，避免误删。
    */
   private void removeStaleTasks() {
	   try {
		   Set<String> activeKeys = new java.util.HashSet<>();
		   QueryWrapper<QuartzTask> activeQ = new QueryWrapper<QuartzTask>();
		   activeQ.eq("isdelete", 0);
		   quartzTaskMapper.selectList(activeQ).forEach(t ->
				   activeKeys.add(t.getName() + "|" + t.getFgroup()));
		   List<QuartzJobsVO> scheduled = this.listScheduler();
		   for (QuartzJobsVO item : scheduled) {
			   String key = item.getJobDetailName() + "|" + item.getGroupName();
			   if (!activeKeys.contains(key)) {
				   this.deleteScheduler(item.getJobDetailName(), item.getGroupName());
			   }
		   }
	   } catch (Exception e) {
		   // 对账清理失败不应阻断任务注册（可用性优先）
		   System.err.println("[refreshTask] removeStaleTasks failed: " + e.getMessage());
	   }
   }

   /**
    * 判断一个任务是否应由当前服务实例注册。
    *
    * <p>规则（修复调度器被清空的核心逻辑）：
    * <ul>
    *   <li>serviceName 为空或 '*'：注册全部任务（历史行为，单机全量模式）；</li>
    *   <li>target 为 '#' / '*' / NULL / 空白：全局任务，任何实例都注册；
    *       AEC-SYNC-* 编排任务均为 '#'，必须命中这条；</li>
    *   <li>target 等于 serviceName：专属本服务的任务；</li>
    *   <li>其它：不匹配，跳过。</li>
    * </ul>
    * 抽成静态方法便于单测覆盖，无需 Spring 容器。
    */
   public static boolean isTaskTargetMatch(String target, String serviceName) {
       if (StrUtil.isBlank(serviceName) || "*".equals(serviceName.trim())) {
           return true;
       }
       if (StrUtil.isBlank(target) || "#".equals(target) || "*".equals(target)) {
           return true;
       }
       return target.trim().equals(serviceName.trim());
   }

   public void insertTask(){
		   QueryWrapper<QuartzTask> queryWrapper=new QueryWrapper<QuartzTask>();
		   queryWrapper.eq("isdelete", 0);
		   List<QuartzTask> list = quartzTaskMapper.selectList(queryWrapper);
		   final String svc = name;
		   list.stream()
		       .filter(t -> isTaskTargetMatch(t.getTarget(), svc))
		       .forEach(item->{
			       // 幂等：缺失的任务补注册；已存在的若 DB 中的 cron 已变化则重建触发器，
			       // 否则改了 t_sys_quartz_task.cron 后重启也不会生效（旧 trigger 仍在内存调度器里）。
			       if(this.findScheduler(item.getName(), item.getFgroup())==false) {
				       this.addScheduler(item);
			       } else {
				       this.syncExistingTaskCron(item);
			       }
		  });

    }

    /** 已注册任务：数据库 cron 与调度器 trigger 不一致时按 DB 重建（幂等对账） */
    private void syncExistingTaskCron(QuartzTask item) {
		try {
			if (StrUtil.isBlank(item.getCron())) return;
			Scheduler scheduler = schedulerFactory.getScheduler();
			Trigger trigger = scheduler.getTrigger(TriggerKey.triggerKey(item.getName(), item.getFgroup()));
			if (!(trigger instanceof CronTrigger)) return;
			String cur = ((CronTrigger) trigger).getCronExpression();
			if (!item.getCron().trim().equals(cur)) {
				scheduler.deleteJob(JobKey.jobKey(item.getName(), item.getFgroup()));
				this.addScheduler(item);
			}
		} catch (Exception e) {
			System.err.println("[refreshTask] syncExistingTaskCron failed name=" + item.getName() + ": " + e.getMessage());
		}
    }

    /**
     * 补跑今日错过的每日单次任务。
     *
     * <p>背景：admin 因程序/配置问题崩溃或部署窗口期间，Quartz(RAMJobStore) 不会补发已错过的
     * 每日任务（如 05:00 的日报请求），导致当天数据缺拉且没有自动补偿。这里在 admin 进程内
     * 周期检查：对「每天固定时刻执行一次」的任务，若今天该时刻已过去、今天日志表中没有任何
     * 执行记录（SUCCESS/FAILED/ERROR），则通过 Quartz triggerJob 立即补触发一次——
     * 复用 QuartzTaskFactory 的分布式锁、HTTP 调用和日志记录。
     *
     * <p>只补错失 8 小时内的任务（避免夜间重启把凌晨任务又全部补跑一遍），
     * 且同一任务同一天以日志表记录为准，不会重复补跑。
     */
    @Override
    public List<String> catchUpMissedDailyTasks() {
        List<String> fired = new ArrayList<>();
        try {
            Date now = new Date();
            Calendar dayStart = Calendar.getInstance();
            dayStart.setTime(now);
            dayStart.set(Calendar.HOUR_OF_DAY, 0);
            dayStart.set(Calendar.MINUTE, 0);
            dayStart.set(Calendar.SECOND, 0);
            dayStart.set(Calendar.MILLISECOND, 0);

            Scheduler scheduler = schedulerFactory.getScheduler();
            QuartzTaskLogMapper logMapper = SpringUtil.getBean(QuartzTaskLogMapper.class);
            List<QuartzTask> tasks = quartzTaskMapper.selectList(new QueryWrapper<QuartzTask>().eq("isdelete", 0));
            if (tasks == null) return fired;
            // 按触发时刻升序：先订单请求、再库存/结算等，保持与日常执行相同的先后顺序。
            // 注意：必须先过滤掉非「每日单次」cron，排序键不能把 null 返回 0 混排（否则破坏比较器传递性，TimSort 会抛 IllegalArgumentException）
            List<QuartzTask> dailyTasks = new ArrayList<>();
            for (QuartzTask task : tasks) {
                if (parseDailySingleCron(task.getCron()) != null) dailyTasks.add(task);
            }
            dailyTasks.sort((a, b) -> {
                int[] ca = parseDailySingleCron(a.getCron());
                int[] cb = parseDailySingleCron(b.getCron());
                return Integer.compare(ca[0] * 60 + ca[1], cb[0] * 60 + cb[1]);
            });
            for (QuartzTask task : dailyTasks) {
                int[] hm = parseDailySingleCron(task.getCron());
                if (hm == null) continue;
                Calendar fireAt = Calendar.getInstance();
                fireAt.setTime(now);
                fireAt.set(Calendar.HOUR_OF_DAY, hm[0]);
                fireAt.set(Calendar.MINUTE, hm[1]);
                fireAt.set(Calendar.SECOND, 0);
                fireAt.set(Calendar.MILLISECOND, 0);
                long diff = now.getTime() - fireAt.getTimeInMillis();
                if (diff < 2 * 60 * 1000L) continue;          // 未到点或刚过点，交给正常调度
                if (diff > 8 * 3600 * 1000L) continue;        // 只补 8 小时内错过的任务
                JobKey jobKey = JobKey.jobKey(task.getName(), task.getFgroup());
                if (!scheduler.checkExists(jobKey)) continue; // 当前实例不负责该任务
                if (logMapper == null) continue;
                Long todayCount = logMapper.selectCount(new QueryWrapper<QuartzTaskLog>()
                        .eq("task_name", task.getName())
                        .ge("start_time", dayStart.getTime())
                        .in("status", Arrays.asList("SUCCESS", "FAILED", "ERROR")));
                if (todayCount != null && todayCount > 0) continue;
                scheduler.triggerJob(jobKey);
                fired.add(task.getName());
                log.warn("[scheduler-catchup] 补触发今日错过的每日任务: {} cron={} 已过{}分钟",
                        task.getName(), task.getCron(), diff / 60000);
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (Exception e) {
            log.error("[scheduler-catchup] catchUpMissedDailyTasks failed", e);
        }
        return fired;
    }

    /** 解析「每天固定一次」的 6 段 cron（如 "0 0 5 * * ?"）；不是则返回 null */
    private static int[] parseDailySingleCron(String cron) {
        if (StrUtil.isBlank(cron)) return null;
        String[] p = cron.trim().split("\\s+");
        if (p.length != 6) return null;
        if (!"0".equals(p[0])) return null;
        if (!p[1].matches("\\d{1,2}") || !p[2].matches("\\d{1,2}")) return null;
        if (!"*".equals(p[3]) || !"*".equals(p[4])) return null;
        if (!"*".equals(p[5]) && !"?".equals(p[5])) return null;
        int h = Integer.parseInt(p[2]);
        int m = Integer.parseInt(p[1]);
        if (h < 0 || h > 23 || m < 0 || m > 59) return null;
        return new int[]{h, m};
    }

    @Override
    public List<QuartzTask> getTaskList() {
        return quartzTaskMapper.selectList(null);
    }

    @Override
    public void disableApi(QuartzTask task) {
        QuartzTask entity = quartzTaskMapper.selectById(task.getId());
        if(entity!=null){
            entity.setIsdelete(true);
            quartzTaskMapper.updateById(entity);
        }
    }

    @Override
    public void enableApi(QuartzTask task) {
        QuartzTask entity = quartzTaskMapper.selectById(task.getId());
        if(entity!=null){
            entity.setIsdelete(false);
            quartzTaskMapper.updateById(entity);
        }
    }


    @Override
    public boolean updateScheduler(String jobDetailName, String jobDetailGroup, String cron) {
        try {
          	Scheduler scheduler = schedulerFactory.getScheduler();
            JobKey jobKey = JobKey.jobKey(jobDetailName, jobDetailGroup);
            if (!CronExpression.isValidExpression(cron) || !scheduler.checkExists(jobKey)) {
                return false;
            }
            //triggerKey为添加定时任务时配置的name,group，这里是添加的时候设置的name跟group跟jobdetail是一样的
            TriggerKey triggerKey = TriggerKey.triggerKey(jobDetailName, jobDetailGroup);
            Trigger newTrigger = TriggerBuilder
                    .newTrigger()
                    .withIdentity(triggerKey)
                    .withSchedule(CronScheduleBuilder.cronSchedule(cron)).build();
 
            scheduler.rescheduleJob(triggerKey, newTrigger);
            return true;
        } catch (SchedulerException e) {
            e.printStackTrace();
            return false;
        }
    }
 
    @Override
    public boolean deleteScheduler(String jobDetailName, String jobDetailGroup) {
        try {
          	Scheduler scheduler = schedulerFactory.getScheduler();
            JobKey jobKey = JobKey.jobKey(jobDetailName, jobDetailGroup);
            if (!scheduler.checkExists(jobKey)) {
                return false;
            }
            scheduler.deleteJob(jobKey);
            return true;
        } catch (SchedulerException e) {
            e.printStackTrace();
            return false;
        }
    }
 
    @Override
    public boolean puaseScheduler(String jobDetailName, String jobDetailGroup) {
        try {
          	Scheduler scheduler = schedulerFactory.getScheduler();
            JobKey jobKey = JobKey.jobKey(jobDetailName, jobDetailGroup);
            if (!scheduler.checkExists(jobKey)) {
                return false;
            }
            scheduler.pauseJob(jobKey);
            return true;
        } catch (SchedulerException e) {
            e.printStackTrace();
            return false;
        }
    }
 
    @Override
    public boolean resumeScheduler(String jobDetailName, String jobDetailGroup) {
        try {
          	Scheduler scheduler = schedulerFactory.getScheduler();
            JobKey jobKey = JobKey.jobKey(jobDetailName, jobDetailGroup);
            if (!scheduler.checkExists(jobKey)) {
                return false;
            }
            scheduler.resumeJob(jobKey);
            return true;
        } catch (SchedulerException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean findScheduler(String jobDetailName, String jobDetailGroup) {
        try {
          	Scheduler scheduler = schedulerFactory.getScheduler();
            JobKey jobKey = JobKey.jobKey(jobDetailName, jobDetailGroup);
            if (!scheduler.checkExists(jobKey)) {
                return false;
            }
            return true;
        } catch (SchedulerException e) {
            e.printStackTrace();
            return false;
        }
    }
    
	 
	public List<QuartzJobsVO> listScheduler() {
		// TODO Auto-generated method stub
      	Scheduler scheduler = schedulerFactory.getScheduler();
		 GroupMatcher<JobKey> matcher = GroupMatcher.anyJobGroup();
	        Set<JobKey> jobKeys = null;
	        List<QuartzJobsVO> jobList = new ArrayList<QuartzJobsVO>();
	        try {
	            jobKeys = scheduler.getJobKeys(matcher);
	            for (JobKey jobKey : jobKeys) {
	                List<? extends Trigger> triggers = scheduler.getTriggersOfJob(jobKey);
	                for (Trigger trigger : triggers) {
	                    QuartzJobsVO job = new QuartzJobsVO();
	                    job.setJobDetailName(jobKey.getName());
	                    job.setGroupName(jobKey.getGroup());
	                    job.setJobCronExpression("触发器:" + trigger.getKey());
	                    Trigger.TriggerState triggerState = scheduler.getTriggerState(trigger.getKey());
	                    job.setStatus(triggerState.name());
	                    if (trigger instanceof CronTrigger) {
	                        CronTrigger cronTrigger = (CronTrigger) trigger;
	                        String cronExpression = cronTrigger.getCronExpression();
	                        job.setJobCronExpression(cronExpression);
	                        job.setTimeZone(cronTrigger.getTimeZone().getID());
	                    }
	                    jobList.add(job);
	                }
	            }
	 
	        } catch (SchedulerException e) {
	            e.printStackTrace();
	        }
	        return jobList;

	}
  
}
