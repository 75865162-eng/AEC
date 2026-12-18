package com.aec.common.service.impl;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

import com.aec.common.service.SystemSchedulerService;

 

@Configuration
// 隔离诊断开关：默认执行（生产行为不变）；诊断时传 -Daec.init.scheduler=false 跳过，
// 避免临时诊断进程 deleteAllTask()+insertTask() 写入生产 Quartz 库(db_quartz)。
@ConditionalOnProperty(name = "aec.init.scheduler", havingValue = "true", matchIfMissing = true)
public class SystemSchedulerInit implements ApplicationRunner {

   @Value("${spring.profiles.active}")
   String profile;
   @Value("${spring.application.name}")
   String server;

   @Autowired
   SystemSchedulerService systemSchedulerService;

   
   public String getProfile() {
	return profile;
   }

 
	public String getServer() {
		return server;
	}
	
 

   /** 错过的每日任务补跑检查线程：admin 启动恢复后周期巡检，避免一次漏跑导致当天数据永久缺失 */
   private static final ScheduledExecutorService CATCH_UP_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
	   Thread t = new Thread(r, "scheduler-catchup");
	   t.setDaemon(true);
	   return t;
   });
   private static volatile boolean catchUpStarted = false;

@Override
   public void run(ApplicationArguments args) throws Exception {
		    systemSchedulerService.refreshTask();
		    if (!catchUpStarted) {
			    catchUpStarted = true;
			    // 启动 90 秒后开始（等待本机网关/自身 HTTP 就绪），之后每 10 分钟检查一次
			    CATCH_UP_EXECUTOR.scheduleWithFixedDelay(() -> {
				    try {
					    systemSchedulerService.catchUpMissedDailyTasks();
				    } catch (Exception e) {
					    try {
						    org.slf4j.LoggerFactory.getLogger(SystemSchedulerInit.class)
								    .warn("[scheduler-catchup] execute failed: {}", e.getMessage());
					    } catch (Exception ignore) {
					    }
				    }
			    }, 90, 600, TimeUnit.SECONDS);
		    }
   }
}
 