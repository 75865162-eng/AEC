package com.aec.amazon.inventory.pojo.dto;

import com.aec.common.pojo.entity.BasePageQuery;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 补货建议查询参数
 *
 * @author aec team
 * @since 2026-12-06
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ReplenishDTO extends BasePageQuery {

    String shopid;
    String groupid;
    String marketplaceid;
    String search;

    /** 补货状态过滤：all=全部，warning=仅预警，normal=正常 */
    String replenishStatus;
}
