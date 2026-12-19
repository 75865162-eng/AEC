package com.aec.sys.tool.controller;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aec.common.mvc.BizException;
import com.aec.common.result.Result;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;
import com.aec.sys.tool.mapper.SysUserTableConfigMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.annotations.Api;
import lombok.RequiredArgsConstructor;

/**
 * 账号级表格列配置：显隐、顺序、列宽按当前登录账号分别保存。
 */
@Api(tags = "账号级表格列配置")
@RestController
@RequestMapping("/api/v1/sysUserTableConfig")
@RequiredArgsConstructor
public class SysUserTableConfigController {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private final SysUserTableConfigMapper sysUserTableConfigMapper;

    @GetMapping("/get")
    public Result<?> get(@RequestParam("tableKey") String tableKey) {
        String configJson = sysUserTableConfigMapper.selectConfigJson(currentUserId(), validateTableKey(tableKey));
        if (configJson == null || configJson.isEmpty()) {
            return Result.success();
        }
        try {
            List<Map<String, Object>> config = OBJECT_MAPPER.readValue(
                    configJson, new TypeReference<List<Map<String, Object>>>() {});
            return Result.success(config);
        } catch (Exception e) {
            throw new BizException("列配置解析失败");
        }
    }

    @PostMapping("/save")
    public Result<?> save(@RequestBody Map<String, Object> body) {
        if (body == null) {
            throw new BizException("列配置不能为空");
        }
        Object tableKeyValue = body.get("tableKey");
        String tableKey = validateTableKey(tableKeyValue == null ? null : String.valueOf(tableKeyValue));
        Object config = body.get("config");
        if (!(config instanceof List)) {
            throw new BizException("列配置格式错误");
        }
        List<?> columns = (List<?>) config;
        if (columns.isEmpty() || columns.size() > 200) {
            throw new BizException("列配置数量不合法");
        }
        for (Object column : columns) {
            if (!(column instanceof Map)) {
                throw new BizException("列配置格式错误");
            }
            Map<?, ?> columnMap = (Map<?, ?>) column;
            if (!(columnMap.get("key") instanceof String) || String.valueOf(columnMap.get("key")).isEmpty()) {
                throw new BizException("列配置缺少列标识");
            }
            if (columnMap.get("visible") != null && !(columnMap.get("visible") instanceof Boolean)) {
                throw new BizException("列显示值不合法");
            }
            if (columnMap.get("width") != null) {
                if (!(columnMap.get("width") instanceof Number)) {
                    throw new BizException("列宽值不合法");
                }
                double width = ((Number) columnMap.get("width")).doubleValue();
                if (width < 30 || width > 2000) {
                    throw new BizException("列宽超出允许范围");
                }
            }
        }
        String configJson;
        try {
            configJson = OBJECT_MAPPER.writeValueAsString(columns);
        } catch (Exception e) {
            throw new BizException("列配置序列化失败");
        }
        if (configJson.length() > 20000) {
            throw new BizException("列配置过大");
        }
        sysUserTableConfigMapper.upsertConfig(currentUserId(), tableKey, configJson);
        return Result.success(true);
    }

    private BigInteger currentUserId() {
        UserInfo user = UserInfoContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException("未获取到当前登录账号");
        }
        try {
            return new BigInteger(user.getId());
        } catch (NumberFormatException e) {
            throw new BizException("当前账号ID不合法");
        }
    }

    private String validateTableKey(String tableKey) {
        if (tableKey == null || !tableKey.matches("[A-Za-z0-9_.:-]{1,100}")) {
            throw new BizException("表格标识不合法");
        }
        return tableKey;
    }
}
