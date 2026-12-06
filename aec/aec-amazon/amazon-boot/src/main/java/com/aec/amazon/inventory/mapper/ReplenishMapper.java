package com.aec.amazon.inventory.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aec.amazon.inventory.pojo.dto.ReplenishDTO;
import com.aec.amazon.inventory.pojo.vo.ReplenishVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 补货建议 Mapper
 *
 * @author aec team
 * @since 2026-12-06
 */
@Mapper
public interface ReplenishMapper {

    IPage<ReplenishVo> selectReplenishPage(Page<?> page, @Param("param") ReplenishDTO param);
}
