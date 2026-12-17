package com.aec.amazon.common.service.impl;

import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;


import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.googlecode.aviator.AviatorEvaluator;
import com.googlecode.aviator.Expression;
import com.aec.amazon.common.mapper.DaysalesFormulaMapper;
import com.aec.amazon.common.pojo.entity.DaysalesFormula;
import com.aec.amazon.common.service.IDaysalesFormulaService;

import lombok.RequiredArgsConstructor;
@Service("daysalesFormulaService")
@RequiredArgsConstructor
public class DaysalesFormulaServiceImpl  extends ServiceImpl<DaysalesFormulaMapper, DaysalesFormula> implements IDaysalesFormulaService{
	
	public static int getAvgSales(DaysalesFormula dayformula, int summonth, int sumseven, int sumhalfmonth, Date openDay) {
		int qty = 0;
		double monthday = 30.0;
		double halfmonthday = 15.0;
		double weekday = 7.0;
		double monthrate = 0.2;
		double halfmonthrate = 0.3;
		double weekdayrate = 0.5;
		if (openDay != null) {
			Calendar c = Calendar.getInstance();
			long diff = c.getTime().getTime() - openDay.getTime();// 这样得到的差值是微秒级别
			long days = diff / (1000 * 60 * 60 * 24);
			if (days > 1) {
				days = days - 1;
			}
			if (days != 0) {
				if (days < weekday) {
					weekday = days;
					halfmonthday = days;
					monthday = days;
				} else if (days < halfmonthday) {
					halfmonthday = days;
					monthday = days;
				} else if (days < monthday) {
					monthday = days;
				}
			}
		}
		double dayquantity = 0;
		if (dayformula != null && dayformula.getFormula() != null) {
		    HashMap<String,Object> param=new HashMap<String,Object>();
		    param.put("sumhalfmonth", sumhalfmonth);
		    param.put("summonth", summonth);
		    param.put("sumseven", sumseven);
		    Expression compiledExp = AviatorEvaluator.compile(dayformula.getFormula());
			Object result = compiledExp.execute(param);
			
			dayquantity =Double.parseDouble(result.toString());
		} else {
			dayquantity = (summonth * monthrate) / (monthday) + (sumseven * weekdayrate) / (weekday)
					+ (sumhalfmonth * halfmonthrate) / (halfmonthday);
		}
		qty = (int) Math.ceil(dayquantity * 10);
		int dom = qty % 10;
		if (dom > 8) {
			qty = qty / 10 + 1;
		} else {
			qty = qty / 10;
		}
		return qty;
	}

	/**
	 * 加权日均销量（保留 2 位小数，不做整数化取整）。
	 *
	 * <p>背景：旧 getAvgSales 会把日均整数化（慢销品日销&lt;0.9 直接归 0），
	 * 导致补货引擎 131 行「月销&gt;0 但日均=0」被判无法预测。补货建议需用精确日均，
	 * 其余历史调用方继续使用旧整数口径，二者互不影响。</p>
	 */
	public static double getAvgSalesDouble(DaysalesFormula dayformula, int summonth, int sumseven, int sumhalfmonth, Date openDay) {
		double monthday = 30.0;
		double halfmonthday = 15.0;
		double weekday = 7.0;
		double monthrate = 0.2;
		double halfmonthrate = 0.3;
		double weekdayrate = 0.5;
		if (openDay != null) {
			Calendar c = Calendar.getInstance();
			long diff = c.getTime().getTime() - openDay.getTime();
			long days = diff / (1000 * 60 * 60 * 24);
			if (days > 1) {
				days = days - 1;
			}
			if (days != 0) {
				if (days < weekday) {
					weekday = days;
					halfmonthday = days;
					monthday = days;
				} else if (days < halfmonthday) {
					halfmonthday = days;
					monthday = days;
				} else if (days < monthday) {
					monthday = days;
				}
			}
		}
		double dayquantity = 0;
		if (dayformula != null && dayformula.getFormula() != null) {
		    HashMap<String,Object> param=new HashMap<String,Object>();
		    param.put("sumhalfmonth", sumhalfmonth);
		    param.put("summonth", summonth);
		    param.put("sumseven", sumseven);
		    Expression compiledExp = AviatorEvaluator.compile(dayformula.getFormula());
			Object result = compiledExp.execute(param);
			dayquantity = Double.parseDouble(result.toString());
		} else {
			dayquantity = (summonth * monthrate) / (monthday) + (sumseven * weekdayrate) / (weekday)
					+ (sumhalfmonth * halfmonthrate) / (halfmonthday);
		}
		return Math.round(dayquantity * 100) / 100.0;
	}
	
	
	@Cacheable(value = "DaysalesFormulaCache",  key="#shopid")
	public DaysalesFormula selectByShopid(String shopid) {
		return this.baseMapper.selectByShopid(shopid);
	}

	 

	 
	
	
}
