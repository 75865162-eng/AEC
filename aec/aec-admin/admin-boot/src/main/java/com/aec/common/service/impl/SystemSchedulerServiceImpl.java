package com.aec.common.service.impl;


import java.util.ArrayList;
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
import com.aec.common.mapper.QuartzTaskMapper;
import com.aec.common.pojo.entity.QuartzJobsVO;
import com.aec.common.pojo.entity.QuartzTask;
import com.aec.common.service.SystemSchedulerService;

import cn.hutool.core.util.StrUtil;

import org.springframework.beans.factory.annotation.Value;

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
