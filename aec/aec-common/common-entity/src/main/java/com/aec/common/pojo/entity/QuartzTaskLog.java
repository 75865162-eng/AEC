package com.aec.common.pojo.entity;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

/**
 * 定时任务执行记录（P1-03 调度治理）。
 * 每次触发落一行：开始/结束时间、耗时、状态、返回码、错误摘要，用于排查漏跑/超时/失败。
 */
@Data
@TableName("t_sys_quartz_task_log")
public class QuartzTaskLog {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("task_id")
    private String taskId;

    @TableField("task_name")
    private String taskName;

    @TableField("fgroup")
    private String fgroup;

    @TableField("job_path")
    private String jobPath;

    /** 执行实例（aec.instance / hostname） */
    @TableField("instance")
    private String instance;

    @TableField("start_time")
    private Date startTime;

    @TableField("end_time")
    private Date endTime;

    @TableField("duration_ms")
    private Long durationMs;

    /** SUCCESS / FAILED / SKIPPED（抢锁失败）/ ERROR（执行异常） */
    @TableField("status")
    private String status;

    @TableField("result_code")
    private String resultCode;

    @TableField("error_msg")
    private String errorMsg;
}
