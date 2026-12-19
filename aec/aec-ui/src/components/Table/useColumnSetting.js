import { reactive, computed } from 'vue';

/**
 * 通用表格自定义列设置（隐藏 / 排序 / 移位置）
 *
 * 设计目标：任意页面只需提供列元数据，即可获得与本机浏览器持久化的列配置；
 * 不依赖后端字段配置表，适合静态 el-table-column 页面通过 v-for 动态渲染列。
 *
 * 列元数据项：
 *   { prop, label, locked?, defaultVisible?, ...其余字段原样保留（如 width/dim） }
 *   - locked: true 表示固定列（如 fixed left 的图片/名称），始终显示且位置固定在头部，不参与拖拽
 *   - defaultVisible: false 表示默认隐藏
 *
 * 用法：
 *   const { columns, visibleColumns, updateColumns, resetColumns } =
 *     useColumnSetting('erp:localproduct', COLUMN_META)
 *   <ColumnSetting :columns="columns" @update:columns="updateColumns" @reset="resetColumns" />
 *   <template v-for="col in visibleColumns" :key="col.prop"> <el-table-column v-if="col.prop === 'xxx'" .../> ...
 *
 * 持久化：localStorage key = aec:column-setting:<storageKey>，仅存 {prop, visible} 序列；
 * 页面新增列会自动追加显示，元数据已删除的列自动忽略。
 */
export function useColumnSetting(storageKey, defaultColumns = []) {
	const meta = defaultColumns.map(c => ({ ...c, locked: !!c.locked }));
	const storage = `aec:column-setting:${storageKey || 'default'}`;

	function normalize(list) {
		const saved = Array.isArray(list) ? list : [];
		const savedMap = new Map();
		saved.forEach(item => {
			if (item && item.prop && !savedMap.has(item.prop)) savedMap.set(item.prop, item);
		});
		// 固定列按元数据定义顺序置顶，始终显示
		const locked = meta.filter(m => m.locked).map(m => ({ ...m, visible: true }));
		// 可配置列：按已保存顺序排列；已保存但元数据中已不存在的列丢弃；新增列追加在末尾
		const free = [];
		saved.forEach(item => {
			if (!item || !item.prop) return;
			const m = meta.find(x => x.prop === item.prop);
			if (!m || m.locked) return;
			if (free.some(x => x.prop === m.prop)) return;
			free.push({ ...m, visible: item.visible !== false });
		});
		meta.forEach(m => {
			if (m.locked || free.some(x => x.prop === m.prop)) return;
			free.push({ ...m, visible: m.defaultVisible !== false });
		});
		return [...locked, ...free];
	}

	function load() {
		try {
			const raw = localStorage.getItem(storage);
			return normalize(raw ? JSON.parse(raw) : null);
		} catch (e) {
			return normalize(null);
		}
	}

	function persist(list) {
		try {
			localStorage.setItem(storage, JSON.stringify(
				list.filter(c => !c.locked).map(c => ({ prop: c.prop, visible: c.visible !== false }))
			));
		} catch (e) { /* 隐私模式/配额异常时不影响当前会话使用 */ }
	}

	const state = reactive({ list: load() });

	const columns = computed(() => state.list);
	const visibleColumns = computed(() => state.list.filter(c => c.visible));

	function updateColumns(list) {
		const next = normalize(list);
		state.list = next;
		persist(next);
	}

	function resetColumns() {
		state.list = normalize(null);
		try { localStorage.removeItem(storage); } catch (e) { /* ignore */ }
	}

	return { columns, visibleColumns, updateColumns, resetColumns };
}

export default useColumnSetting;
