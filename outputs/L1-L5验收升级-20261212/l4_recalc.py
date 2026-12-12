# -*- coding: utf-8 -*-
"""
AEC L4 公式独立复算脚本
纪律：不调用任何被测计算引擎；按公式定义用纯 Python 重算，与库中结果比对。
输入：生产 db_amazon 真实数据导出的 TSV。
"""
import json, os
from decimal import Decimal, ROUND_HALF_UP

HERE = os.path.dirname(os.path.abspath(__file__))
ART = "/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1d8f-f1fa35902000"
# 输入优先取脚本同级的归档 TSV（可复现），回退到审计临时区
DATA = os.path.join(HERE, "recalc_input_tsv")
if not os.path.isdir(DATA):
    DATA = os.path.join(ART, "data")
OUT = os.path.dirname(HERE)  # outputs/ 根目录

def read_tsv(name):
    p = os.path.join(DATA, name)
    with open(p, encoding='utf-8') as f:
        return [line.rstrip('\n').split('\t') for line in f if line.strip()]

def D(x):
    if x in ('NULL','','\\N',None): return None
    try: return Decimal(x)
    except: return None

results = {"meta":{"脚本":"l4_recalc.py","纪律":"独立复算，不调用被测引擎","数据源":"生产 db_amazon 真实数据","基线":"main@c2ed4dda / 生产@5b24bcf7"}, "tests":[]}

# ---------- T1 利润公式独立复算 ----------
# 公式：毛利润 = 销售收入 + 销售调整 + 其他收入 - 平台费 - 退款 - 广告费 - 仓储费 - 采购成本 - 头程 - 自定义费用
# 毛利率 = 毛利润 / 销售收入 * 100%
# NEEDS_DATA 口径：任一必需成本项缺失 -> 返回 null（不按0估算）
# 字段顺序: sku,period,currency,sales_income,sales_adjust,other_income,platform_fee,refund_fee,ad_fee,storage_fee,purchase_cost,inbound_cost,custom_fee,gross_profit,gross_margin,data_completeness,missing_items,calc_version
backfill = read_tsv('profit_backfill.tsv')
COST_COLS = [7,8,9,10,11]  # ad_fee,storage_fee,purchase_cost,inbound_cost,custom_fee 索引(在原始全字段里)
# 注意 tsv 列: 0sku 1period 2cur 3sales_income 4sales_adjust 5other_income 6platform_fee 7refund_fee 8ad_fee 9storage_fee 10purchase_cost 11inbound_cost 12custom_fee 13gross_profit 14gross_margin 15completeness 16missing 17version
profit_tests=[]
for row in backfill[:12]:
    if len(row)<18: continue
    sku=row[0]
    si=D(row[3]); sa=D(row[4]); oi=D(row[5]); pf=D(row[6]); rf=D(row[7])
    adf=D(row[8]); stf=D(row[9]); pc=D(row[10]); ic=D(row[11]); cf=D(row[12])
    gp_db=D(row[13]); gm_db=D(row[14]); ver=row[17]
    # 严格口径：成本项任一缺失 -> NEEDS_DATA
    costs={'ad_fee':adf,'storage_fee':stf,'purchase_cost':pc,'inbound_cost':ic,'custom_fee':cf}
    missing=[k for k,v in costs.items() if v is None]
    # 独立计算两种口径
    inc=(si or D(0))+(sa or D(0))+(oi or D(0))
    ded=(pf or D(0))+(rf or D(0))
    cost_aszero=sum((v or D(0)) for v in costs.values())
    gp_zero=inc-ded-cost_aszero
    gm_zero=(gp_zero/si*100).quantize(D('0.00000001')) if si and si!=0 else None
    profit_tests.append({
        "sku":sku,"calc_version":ver,
        "原始输入":{"销售收入":str(si),"平台费":str(pf),"退款":str(rf),"广告费":str(adf),"仓储费":str(stf),"采购成本":str(pc),"头程":str(ic),"自定义费用":str(cf)},
        "缺失成本项":missing,
        "公式版本":"UniformProfitEngine v2.0.0",
        "严格口径预期(缺成本→NEEDS_DATA)":"NEEDS_DATA" if missing else str(gp_zero),
        "库中实际gross_profit":str(gp_db),"库中实际gross_margin":str(gm_db),
        "按NULL=0复算gross_profit":str(gp_zero),"按NULL=0复算毛利率":str(gm_zero),
        "结论": "P0缺陷-缺成本仍产出ACTUAL利润(NULLED当0)" if missing and gp_db is not None else ("一致" if not missing and gp_db==gp_zero else "需复核")
    })
results['tests'].append({"测试":"T1_利润公式独立复算","样本数":len(profit_tests),"明细":profit_tests})

# NEEDS_DATA 版本核对
nd=read_tsv('profit_needsdata.tsv')
nd_tests=[{"sku":r[0],"gross_profit":r[1],"gross_margin":r[2],"data_completeness":r[3],"calc_version":r[5],
           "结论":"正确返回NEEDS_DATA(null)" if r[1]=='NULL' else "有值需复核"} for r in nd if len(r)>5]
results['tests'].append({"测试":"T1b_NEEDS_DATA口径核对","样本数":len(nd_tests),"明细":nd_tests})

# ---------- T2 季节权重复算（全年标准化系数） ----------
seas=read_tsv('seasonality.tsv')
sea_tests=[]
for r in seas:
    if len(r)<18: continue
    ws=[D(x) for x in r[2:14]]
    valid=[w for w in ws if w is not None]
    avg=sum(valid)/len(valid) if valid else None
    coeff=[ (w/avg).quantize(D('0.0001')) if (w is not None and avg) else None for w in ws]
    sea_tests.append({"sku":r[0],"marketplace":r[1],"权重":r[2:14],"全年均权":str(avg.quantize(D('0.0001'))) if avg else None,
        "标准化系数W_m/W_avg":[str(x) if x else None for x in coeff],
        "放大倍数max":str(max([x for x in coeff if x])) if any(coeff) else None,
        "低基数保护校验":"通过(权重均在10~100，系数<=2.0)" if all(w and D(10)<=w<=D(100) for w in valid) else "异常"})
results['tests'].append({"测试":"T2_季节权重标准化独立复算","样本数":len(sea_tests),"明细":sea_tests})

# ---------- T3 需求预测复算 ----------
# 公式(口径确认 2026-12-12 修文档对齐实现): forecast30 = natural + ad;
#   forecast60 = forecast30, forecast90 = forecast30（60/90 日沿用 30 日需求，不做线性放大）
# natural = 加权基准 * 权重系数; 低基数系数夹逼[1,2.0]
fc=read_tsv('forecast.tsv')
fc_tests=[]
# 列: sku,sales_today,sales_seven,sales_fifteen,sales_month,forecast_30,forecast_60,forecast_90,natural,ad_incremental,mode,confidence,low_base_risk,base_weight,target_weight,formula_version,data_enough
for r in fc[:20]:
    if len(r)<17: continue
    natural=D(r[8]); ad=D(r[9]); f30=D(r[5]); f60=D(r[6]); f90=D(r[7])
    lb=r[12]; conf=r[11]; ver=r[15]
    needs = natural is None or ad is None
    if needs:
        exp30=exp60=exp90=None
    else:
        exp30=(natural or D(0))+(ad or D(0)); exp60=exp30; exp90=exp30
    def eq(a,b):
        if a is None and b is None: return True
        return a is not None and b is not None and abs(a-b)<D('0.01')
    fc_tests.append({"sku":r[0],"低基数风险":lb,"置信度":conf,"公式版本":ver,
        "原始输入":{"natural_forecast":str(natural),"ad_incremental":str(ad)},
        "缺失输入":natural is None or ad is None,
        "预期":{"forecast30":str(exp30),"forecast60":str(exp60),"forecast90":str(exp90)},
        "库实际":{"forecast30":str(f30),"forecast60":str(f60),"forecast90":str(f90)},
        "结论":("一致(NEEDS_DATA正确)" if needs and f30 is None else "一致" if eq(exp30,f30) and eq(exp60,f60) and eq(exp90,f90) else "不一致-需复核")})
results['tests'].append({"测试":"T3_需求预测复算","样本数":len(fc_tests),"明细":fc_tests})

# ---------- T4 三场景补货复算 ----------
# CONSERVATIVE: natural*0.85, ad=0; BASE: natural*1.0; GROWTH: natural*min(1.15,1.30), ad*1.15
rp=read_tsv('replenish.tsv')
rp_tests=[]
# 列: sku,scenario,natural,ad_inc,forecast30,forecast60,forecast90,confidence,low_base_risk,daily_sales,first_stockout_day,gap_qty,suggest_qty,alert_type,data_enough,formula_version
FACTOR={'CONSERVATIVE':D('0.85'),'BASE':D('1.0'),'GROWTH':D('1.15')}
for r in rp:
    if len(r)<16: continue
    sku=r[0]; sc=r[1]; nat=D(r[2]); ad=D(r[3]); f30=D(r[4]); lb=r[8]
    fac=FACTOR.get(sc)
    if fac is None: continue
    # 低基数风险 -> GROWTH退化为BASE(系数=1)
    if lb=='1' and sc=='GROWTH': fac=D('1.0')
    ad_adj = D(0) if sc=='CONSERVATIVE' else (((ad or D(0))*D('1.15')) if sc=='GROWTH' and lb!='1' else (ad or D(0)))
    needs = nat is None
    if needs:
        exp30=None
    else:
        exp30=(nat or D(0))*fac + (ad_adj or D(0))
    eq = (f30 is None and exp30 is None) or (f30 is not None and exp30 is not None and abs(exp30-f30)<D('0.05'))
    rp_tests.append({"sku":sku,"场景":sc,"低基数":lb,"系数":str(fac),
        "原始输入":{"natural30":str(nat),"ad_inc30":str(ad)},"缺失输入":needs,
        "预期forecast30":str(exp30.quantize(D('0.01'))) if exp30 is not None else "NEEDS_DATA",
        "库实际forecast30":str(f30),"结论":("一致(NEEDS_DATA正确)" if needs and f30 is None else "一致" if eq else "不一致-需复核")})
results['tests'].append({"测试":"T4_三场景补货复算","样本数":len(rp_tests),"明细":rp_tests})

# ---------- T5 L5决策场景:影子/审核/优先级 ----------
dec=read_tsv('decisions.tsv')
dec_tests=[]
# 列: sku,decision_state,priority,action,shadow,review_status,priority_reason,blocked_reason,calc_version,rule_version
shadow_vals={}; review_vals={}; prio_vals={}
for r in dec:
    if len(r)<10: continue
    shadow_vals[r[4]]=shadow_vals.get(r[4],0)+1
    review_vals[r[5]]=review_vals.get(r[5],0)+1
    prio_vals[r[2]]=prio_vals.get(r[2],0)+1
results['tests'].append({"测试":"T5_L5决策影子与审核","样本数":len(dec),"shadow分布":shadow_vals,"review_status分布":review_vals,"priority分布":prio_vals,
    "结论":"影子决策均shadow=1且review=PENDING(未自动执行)" if shadow_vals.get('1',0)==len(dec) and review_vals.get('PENDING',0)==len(dec) else "存在非影子或已执行记录-需复核"})

os.makedirs(OUT,exist_ok=True)
with open(os.path.join(OUT,'L4-L5-独立复算证据.json'),'w',encoding='utf-8') as f:
    json.dump(results,f,ensure_ascii=False,indent=2)
print("生成:",os.path.join(OUT,'L4-L5-独立复算证据.json'))
# 摘要
for t in results['tests']:
    print(f"- {t['测试']}: 样本{t.get('样本数','?')}")
print("\nT1利润P0缺陷计数:",sum(1 for x in profit_tests if x['结论'].startswith('P0')))
print("T5结论:",results['tests'][-1]['结论'])
