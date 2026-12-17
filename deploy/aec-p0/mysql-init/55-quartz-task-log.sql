-- P1-03 调度治理：定时任务执行记录（启动/结束/耗时/状态/错误摘要）
-- 由定时任务执行器 QuartzTaskFactory 写入；保留最近 30 天由日常清理脚本处理。
CREATE TABLE IF NOT EXISTS db_admin.t_sys_quartz_task_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  task_id VARCHAR(64) DEFAULT NULL,
  task_name VARCHAR(128) DEFAULT NULL,
  fgroup VARCHAR(64) DEFAULT NULL,
  job_path VARCHAR(512) DEFAULT NULL,
  instance VARCHAR(64) DEFAULT NULL,
  start_time DATETIME(3) NOT NULL,
  end_time DATETIME(3) DEFAULT NULL,
  duration_ms BIGINT DEFAULT NULL,
  status VARCHAR(16) NOT NULL,
  result_code VARCHAR(32) DEFAULT NULL,
  error_msg VARCHAR(1000) DEFAULT NULL,
  PRIMARY KEY (id),
  KEY idx_quartz_task_start (start_time),
  KEY idx_quartz_task_name (task_name, start_time),
  KEY idx_quartz_task_status (status, start_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
