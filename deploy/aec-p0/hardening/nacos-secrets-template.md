# Nacos 密钥外置配置模板（占位示例，无真实值）

> 用途：把 Nacos 配置中的疑似明文密钥改为环境变量占位，密钥值由安全配置管理/环境变量注入。
> **本文件全部为占位符，不含任何真实凭证。** 真伪待人工复核后再迁移。

## aec-commom-ext（对象存储）

```properties
# 迁移前（明文，风险）：
# minio.accessKeyId=<REAL_VALUE_REDACTED>
# minio.accessKeySecret=<REAL_VALUE_REDACTED>

# 迁移后（占位，值由环境变量注入）：
minio.accessKeyId=${MINIO_ACCESS_KEY}
minio.accessKeySecret=${MINIO_SECRET_KEY}
minio.minio_endpoint=${MINIO_ENDPOINT}
```

## aec-admin（邮件/短信/微信/飞书/AI）

```yaml
# 迁移后（占位示例，键名来自审计实测的 9 类字段）：
spring:
  mail:
    password: ${MAIL_PASSWORD}
aliyun:
  sms:
    access_key_id: ${ALIYUN_SMS_AK}
    access_key_secret: ${ALIYUN_SMS_SK}
wechat:
  small-app-secret: ${WECHAT_MINI_SECRET}
  open-app-secret: ${WECHAT_OPEN_SECRET}
feishu:
  app-secret: ${FEISHU_APP_SECRET}
deepseek:
  token: ${DEEPSEEK_TOKEN}
```

## 迁移纪律

1. 逐一确认字段真伪（部分值可能为 `sk-EXAMPLE_PLACEHOLDER` 等占位/示例，非真实泄露）。
2. 先在测试 namespace 用占位 + 环境变量验证服务正常启动与功能。
3. 生产迁移与密钥轮换同步进行；旧密钥在观察期后才撤销。
4. 迁移过程与结果不得输出真实值到报告/日志/仓库。
