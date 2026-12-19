package com.aec.common.service;


import java.util.List;

import com.aec.common.pojo.entity.QuartzJobsVO;
import com.aec.common.pojo.entity.QuartzTask;


public interface SystemSchedulerService {
    /**
     * 添加
     *
     * @return
     */
    boolean addScheduler(QuartzTask quartzTask);
 
    /**
     * 修改
     *
     * @param jobDetailName
     * @param jobDetailGroup
     * @param cron
     * @return
     */
    boolean updateScheduler(String jobDetailName, String jobDetailGroup, String cron);
 
    /**
     * 删除
     *
     * @param jobDetailName
     * @param jobDetailGroup
     * @return
     */
    boolean deleteScheduler(String jobDetailName, String jobDetailGroup);
 
    /**
     * 暂停
     *
     * @param jobDetailName
     * @param jobDetailGroup
     * @return
     */
    boolean puaseScheduler(String jobDetailName, String jobDetailGroup);
 
    /**
     * 恢复
     *
     * @param jobDetailName
     * @param jobDetailGroup
     * @return
     */
    boolean resumeScheduler(String jobDetailName, String jobDetailGroup);
    public boolean findScheduler(String jobDetailName, String jobDetailGroup) ;

	List<QuartzJobsVO> listScheduler();
	  
	public void refreshTask();
	public void deleteAllTask() ;
	public void insertTask();

    public List<QuartzTask> getTaskList();

    void disableApi(QuartzTask task);

    void enableApi(QuartzTask task);

    void saveQuartzTask(QuartzTask quartzTask);

    /**
     * 补跑今日错过的每日单次任务（如 admin 因崩溃/发布错过 05:00 日报请求窗口）。
     * 仅处理 cron 为「每天固定一次」的任务，且只补错失 8 小时内、今日无执行记录的任务。
     *
     * @return 本次补触发的任务名列表
     */
    List<String> catchUpMissedDailyTasks();
}
 