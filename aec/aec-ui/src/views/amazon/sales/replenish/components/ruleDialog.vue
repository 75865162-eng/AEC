<template>
	<div>
		<el-tabs v-model="activeTab">
			<!-- Tab1：备货周期规则 -->
			<el-tab-pane label="备货规则" name="lead">
				<div class="tip">规则优先级：产品规则 &gt; 物流渠道规则 &gt; 店铺站点规则 &gt; 全局默认。数值越大优先级越高。系统已内置一条默认规则用于计算补货建议，如需调整请直接编辑保存。</div>
				<el-table :data="rules" border size="small">
					<el-table-column label="级别" width="130"><template #default="s">
						<el-tag v-if="s.row.builtin" type="info" size="small" effect="plain">系统默认</el-tag>
						<span v-else>{{ scopeName(s.row.scope) }}</span>
					</template></el-table-column>
					<el-table-column prop="msku" label="产品SKU" width="120" />
					<el-table-column label="站点" width="120" prop="marketplaceid"><template #default="s">{{ formatSiteLabel(s.row) }}</template></el-table-column>
					<el-table-column label="物流渠道" width="130"><template #default="s">{{ routeName(s.row.transtype) }}</template></el-table-column>
					<el-table-column prop="purchase_days" label="采购+生产(天)" width="110" align="right" />
					<el-table-column prop="domestic_process_days" label="国内处理(天)" width="110" align="right" />
					<el-table-column prop="first_leg_days" label="头程(天)" width="90" align="right" />
					<el-table-column prop="oversea_process_days" label="海外仓处理(天)" width="120" align="right" />
					<el-table-column prop="fba_receive_days" label="FBA接收(天)" width="110" align="right" />
					<el-table-column prop="safe_days" label="安全天数" width="90" align="right" />
					<el-table-column prop="target_cover_days" label="目标覆盖天数" width="110" align="right" />
					<el-table-column prop="moq" label="MOQ" width="70" align="right" />
					<el-table-column prop="pack_size" label="包装倍数" width="90" align="right" />
					<el-table-column label="操作" width="120" fixed="right">
						<template #default="s">
							<el-button link type="primary" @click="editRule(s.row)">编辑</el-button>
							<el-button link type="danger" v-if="s.row.scope > 0" @click="delRule(s.row)">删除</el-button>
						</template>
					</el-table-column>
				</el-table>
				<el-button type="primary" size="small" style="margin-top:10px" @click="addRule">新增规则</el-button>

				<el-dialog v-model="ruleEditVisible" title="编辑备货规则" width="50%" append-to-body>
					<el-form :model="editing" label-width="130px" size="small">
						<el-form-item label="规则级别">
							<el-select v-model="editing.scope">
								<el-option label="全局默认" :value="0" />
								<el-option label="店铺站点" :value="1" />
								<el-option label="物流渠道" :value="2" />
								<el-option label="产品" :value="3" />
							</el-select>
						</el-form-item>
						<el-form-item label="产品SKU" v-if="editing.scope === 3"><el-input v-model="editing.msku" /></el-form-item>
						<el-form-item label="站点"><el-input v-model="editing.marketplaceid" placeholder="留空=不限" /></el-form-item>
						<el-form-item label="物流渠道" v-if="editing.scope === 2">
							<el-select v-model="editing.transtype">
								<el-option label="国内仓直发FBA" :value="1" />
								<el-option label="海外仓中转" :value="2" />
							</el-select>
						</el-form-item>
						<el-form-item label="采购+生产(天)"><el-input-number v-model="editing.purchase_days" :min="0" /></el-form-item>
						<el-form-item label="国内仓处理(天)"><el-input-number v-model="editing.domestic_process_days" :min="0" /></el-form-item>
						<el-form-item label="头程(天)"><el-input-number v-model="editing.first_leg_days" :min="0" /></el-form-item>
						<el-form-item label="海外仓处理(天)"><el-input-number v-model="editing.oversea_process_days" :min="0" /></el-form-item>
						<el-form-item label="FBA接收(天)"><el-input-number v-model="editing.fba_receive_days" :min="0" /></el-form-item>
						<el-form-item label="安全天数"><el-input-number v-model="editing.safe_days" :min="0" /></el-form-item>
						<el-form-item label="目标覆盖天数"><el-input-number v-model="editing.target_cover_days" :min="1" /></el-form-item>
						<el-form-item label="断货预警天数"><el-input-number v-model="editing.warn_days" :min="1" /></el-form-item>
						<el-form-item label="MOQ"><el-input-number v-model="editing.moq" :min="1" /></el-form-item>
						<el-form-item label="包装倍数"><el-input-number v-model="editing.pack_size" :min="1" /></el-form-item>
						<el-form-item label="备注"><el-input v-model="editing.remark" type="textarea" /></el-form-item>
					</el-form>
					<template #footer>
						<el-button @click="ruleEditVisible = false">取消</el-button>
						<el-button type="primary" @click="saveRule">保存</el-button>
					</template>
				</el-dialog>
			</el-tab-pane>

			<!-- Tab2：日销量规则(复用现有公式) -->
			<el-tab-pane label="日销量规则" name="sales">
				<div class="tip">加权日均销量 = 各周期日均 × 权重之和。使用可读公式，如：月销量×0.2+15日销量×0.3+7日销量×0.5。可用字段：月销量/30日销量、15日销量、7日销量。</div>
				<el-input v-model="formulaText" type="textarea" :rows="4" placeholder="例如：月销量×0.2+15日销量×0.3+7日销量×0.5" />
				<el-alert :closable="false" type="info" style="margin-top:10px"
					title="权重合计应为100%。保存时后端会校验表达式合法性与字段，公式错误将拒绝保存。" />
			</el-tab-pane>

			<!-- Tab3：淡旺季影响因子(全局开关+强度) -->
			<el-tab-pane label="影响因子" name="season">
				<div class="tip">按商品经营策略的淡旺季权重 W1~W12 修正补货量：月季节指数按全年权重均值标准化，按到货日→到货日+目标覆盖天数的窗口逐日加权得到季节系数，再按强度折算后乘入最终日均，进而影响建议补货量。</div>
				<div class="season-row">
					<span class="season-label">启用淡旺季因子</span>
					<el-switch v-model="seasonEnabled" />
					<span class="season-hint">关闭时对现有补货量零影响</span>
				</div>
				<div class="season-row">
					<span class="season-label">影响强度</span>
					<el-slider v-model="seasonIntensityPct" :min="0" :max="100" :step="5" style="width:260px" :disabled="!seasonEnabled" />
					<span class="season-val">{{ seasonIntensityPct }}%</span>
				</div>
				<el-alert :closable="false" type="info" style="margin-top:10px"
					title="计算规则" description="① 月季节指数 f_m = clamp(w_m ÷ w̄, 0.5, 2.0)：w_m=该月权重（W1~W12，10~100，100=中性），w̄=已配置月份权重均值，缺失月按中性1；② 到货窗口均值 S = 到货日（今天+补货周期）起、目标覆盖天数内逐日 f_m 的平均值；③ 季节系数 S_eff = 1 + (S − 1) × 强度（强度=上面滑块的百分比÷100，如 80%→0.8；低基数=近30天销量<30或上架≤30天时强度折半）；④ 到货窗口预估月销量 = 近30天销量 B × S_eff；⑤ 最终日均 = 加权日均 × S_eff × 历史系数 histCoef（历史权重页配置）；⑥ 目标库存 = ⌈最终日均 × (补货总周期 + 目标覆盖天数 + 安全库存天数)⌉；库存位置 = max(0, FBA可用+在途−预留)；建议补货量 = max(0, 目标库存 − 库存位置)，最终量按 MOQ/包装倍数向上取整。例：B=100，窗口 S=1.2，强度 80% → S_eff=1.16 → 预估月销量=116；若加权日均 2.0、histCoef=1.05 → 最终日均=2.0×1.16×1.05=2.436，补货周期33+覆盖30+安全10=73天 → 目标库存=⌈2.436×73⌉=178。开关关闭/强度=0/无权重/近30天销量≤0 时 S_eff=1，对补货量零影响。" />
			</el-tab-pane>

			<!-- Tab4：P2 历史同期销量叠加层 -->
			<el-tab-pane label="历史权重" name="history">
				<div class="tip">用去年同期真实销量，作为乘在"当前已算结果"上的额外一层，捕捉 W1~W12 表达不了的非季节波动（如 7 月促销暴涨）。历史数据缺失/不完整时自动回退 1.00，不影响原补货量。</div>
				<div class="season-row">
					<span class="season-label">启用历史权重</span>
					<el-switch v-model="histEnabled" />
					<span class="season-hint">关闭时历史系数恒为 1.00</span>
				</div>
				<div class="season-row">
					<span class="season-label">影响权重 α</span>
					<el-slider v-model="histAlphaPct" :min="0" :max="50" :step="1" style="width:260px" :disabled="!histEnabled" />
					<span class="season-val">{{ histAlphaPct }}%</span>
				</div>
				<div class="season-row">
					<span class="season-label">参考窗口(月)</span>
					<el-input-number v-model="histWindow" :min="1" :max="6" :disabled="!histEnabled" size="small" />
					<span class="season-hint">当前月+后续N-1月，默认3</span>
				</div>
				<div class="season-row">
					<span class="season-label">季节来源</span>
					<el-select v-model="seasonSource" size="small" style="width:180px">
						<el-option label="W1~W12 权重表(推荐)" value="W12" />
						<el-option label="工作簿档位(旧)" value="WORKBOOK" />
					</el-select>
				</div>
				<el-alert :closable="false" type="info" style="margin-top:10px"
					title="计算公式" description="历史系数 = clamp(1 + (历史季节指数 − 系统季节指数) × α, 0.70, 1.30)。历史季节指数 = 去年目标窗口日均销量 ÷ 去年全年日均销量；系统季节指数按 §4.3 日历天数加权（W1~W12）。最终日均 = 加权日均 × 季节系数 S_eff × 历史系数 histCoef；历史系数作为销量权重乘入建议补货量。" />
			</el-tab-pane>
		</el-tabs>

		<div class="dialog-footer">
			<el-button @click="$emit('cancel')">取消</el-button>
			<el-button type="primary" @click="save">保存</el-button>
		</div>
	</div>
</template>

<script setup>
	import { ref, reactive, onMounted } from 'vue';
	import { ElMessage, ElMessageBox } from 'element-plus';
	import replenishApi from '@/api/amazon/sales/replenishApi.js';

	const emit = defineEmits(['saved', 'cancel', 'recalc']);
	const activeTab = ref('lead');
	const rules = ref([]);
	const formulaText = ref('');
	const ruleEditVisible = ref(false);
	const editing = reactive({});
	// 淡旺季影响因子（全局开关+强度，强度前端用0-100百分比，后端存0-1）
	const seasonEnabled = ref(false);
	const seasonIntensityPct = ref(0);
	// P2 历史同期销量叠加层（α前端用0-50百分比，后端存0-0.5）
	const histEnabled = ref(false);
	const histAlphaPct = ref(20);
	const histWindow = ref(3);
	const seasonSource = ref('W12');

	function scopeName(s) { return { 0: '全局默认', 1: '店铺站点', 2: '物流渠道', 3: '产品' }[Number(s)] || s; }
	function routeName(t) { return t === 2 ? '海外仓中转' : (t === 1 ? '国内直发FBA' : '不限'); }

	function loadRules() { replenishApi.rules().then(res => { rules.value = res.data || []; }); }
	function loadFormula() {
		replenishApi.loadSalesFormula().then(res => { formulaText.value = res.data || ''; });
	}
	function loadSeasonConfig() {
		replenishApi.loadConfig().then(res => {
			const cfg = res.data || {};
			const en = cfg.season_enabled;
			seasonEnabled.value = en === true || en === 1 || String(en) === 'true';
			const iv = Number(cfg.season_intensity || 0);
			seasonIntensityPct.value = Math.round((iv <= 1 ? iv * 100 : iv) / 5) * 5;
			// P2 历史叠加层配置
			const hen = cfg.history_weight_enabled;
			histEnabled.value = hen === true || hen === 1 || String(hen) === 'true';
			const av = Number(cfg.hist_influence_weight || 0.20);
			histAlphaPct.value = Math.round((av <= 0.5 ? av * 100 : av));
			histWindow.value = Number(cfg.hist_window_months || 3);
			seasonSource.value = cfg.season_source || 'W12';
		});
	}
	function addRule() {
		Object.assign(editing, {
			id: null, scope: 0, msku: '', marketplaceid: '', transtype: 1,
			purchase_days: 3, domestic_process_days: 2, first_leg_days: 25,
			oversea_process_days: 3, fba_receive_days: 3, safe_days: 10,
			target_cover_days: 30, warn_days: 15, moq: 1, pack_size: 1, remark: '',
		});
		ruleEditVisible.value = true;
	}
	function editRule(row) { Object.assign(editing, row); ruleEditVisible.value = true; }
	function saveRule() {
		replenishApi.saveRule({ ...editing }).then(() => {
			ruleEditVisible.value = false; ElMessage.success('备货规则已保存，正在按新规则重新计算…'); loadRules();
			// 规则变更后立即触发重算，让新规则在建议列表中生效（弹窗保持打开，避免打断连续配置）
			emit('recalc');
		});
	}
	function delRule(row) {
		ElMessageBox.confirm('确认删除该规则？', '提示', { type: 'warning' }).then(() =>
			replenishApi.deleteRule(row.id).then(() => { ElMessage.success('已删除'); loadRules(); })
		).catch(() => {});
	}
	function save() {
		if (activeTab.value === 'sales') {
			if (!formulaText.value || !formulaText.value.trim()) { ElMessage.warning('请输入日销量公式'); return; }
			replenishApi.saveSalesFormula(formulaText.value).then(() => {
				ElMessage.success('日销量规则已保存'); emit('saved');
			});
		} else if (activeTab.value === 'season') {
			replenishApi.saveSeasonConfig({
				enabled: seasonEnabled.value,
				intensity: Number((seasonIntensityPct.value / 100).toFixed(2)),
			}).then(() => {
				ElMessage.success('淡旺季影响因子已保存，正在按新配置重新计算…'); emit('recalc'); emit('saved');
			});
		} else if (activeTab.value === 'history') {
			replenishApi.saveHistoryConfig({
				enabled: histEnabled.value,
				alpha: Number((histAlphaPct.value / 100).toFixed(2)),
				windowMonths: histWindow.value,
				seasonSource: seasonSource.value,
			}).then(() => {
				ElMessage.success('历史权重配置已保存，正在按新配置重新计算…'); emit('recalc'); emit('saved');
			});
		} else {
			emit('saved');
		}
	}
	onMounted(() => { loadRules(); loadFormula(); loadSeasonConfig(); });
</script>

<style scoped>
	.tip { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 10px; line-height: 1.6; }
	.dialog-footer { display: flex; justify-content: flex-end; gap: 8px; margin-top: 16px; }
	.season-row { display: flex; align-items: center; gap: 12px; margin: 14px 0; }
	.season-label { width: 110px; font-size: 13px; color: var(--el-text-color-primary); }
	.season-hint { font-size: 12px; color: var(--el-text-color-secondary); }
	.season-val { width: 48px; font-weight: 600; color: var(--el-color-primary); }
</style>
