/**
 * 全站表格自适应高度（战略级 UI 密度升级）
 *
 * 背景：大量列表页把 el-table 高度写死为 calc(100vh - Npx) 或 100~250px，页面底部留下大片空白。
 * 方案：不改业务组件，路由切换/窗口缩放/数据异步渲染后，自动把「带显式高度的主列表表格」
 * 拉伸到视口剩余高度（预留表格下方分页/批量条等真实内容），只放大不缩小，避免破坏原布局。
 * 跳过弹窗、抽屉、气泡内表格（这些按内容自适应即可）。
 */
let observer = null;
let timer = null;
let installed = false;

function isInOverlay(el) {
	return !!(el.closest && el.closest('.el-dialog, .el-drawer, .el-message-box, .el-popper, .el-overlay'));
}

function fitOne(table) {
	if (!table || !table.isConnected) return;
	if (isInOverlay(table)) return;
	const style = table.style;
	const rect = table.getBoundingClientRect();
	if (rect.width <= 0 || rect.height <= 0) return; // 隐藏页签内的表格
	const vh = window.innerHeight || document.documentElement.clientHeight;

	// 计算表格下方仍真实占位的元素（分页、批量操作条、底部按钮等）底部位置
	const root = table.closest('.main-sty, .app-container, .el-main') || document.body;
	// 未显式设定高度的表格只在「页面主列表唯一表格」时铺满（避免多表格详情页被逐个撑开）
	const explicit = !!(style && style.height);
	if (!explicit && root.querySelectorAll('.el-table').length > 1) return;

	// 记录原始高度（首次 fit 前）
	if (table.dataset.fitOrig == null) {
		table.dataset.fitOrig = String(Math.round(rect.height));
	}
	const orig = Number(table.dataset.fitOrig) || Math.round(rect.height);
	let bottom = rect.bottom;
	const all = root.querySelectorAll('*');
	for (let i = 0; i < all.length; i++) {
		const el = all[i];
		if (el === table || table.contains(el) || el.contains(table)) continue;
		if (isInOverlay(el)) continue;
		const cs = window.getComputedStyle(el);
		if (cs.display === 'none' || cs.visibility === 'hidden') continue;
		const r = el.getBoundingClientRect();
		if (r.height <= 0 || r.width <= 0) continue;
		// 只关心位于表格下方且当前视口内的内容
		if (r.top >= rect.bottom - 2 && r.top < vh) {
			if (r.bottom > bottom) bottom = r.bottom;
		}
	}
	const reserve = Math.max(0, bottom - rect.bottom);
	// 底部预留 24px：吸收表格数据加载后工具栏/统计卡换行导致的布局位移，避免分页被挤出视口
	const footPad = 24;
	const avail = vh - rect.top - reserve - footPad;
	// 只放大不缩小；最小 180，最大不超过视口剩余
	const target = Math.max(orig, Math.min(avail, vh - rect.top - footPad), 180);
	if (Math.abs(target - rect.height) < 2) return;
	style.height = Math.round(target) + 'px';
}

export function fitPageTables() {
	const tables = document.querySelectorAll('.el-table');
	for (let i = 0; i < tables.length; i++) fitOne(tables[i]);
}

function schedule(delay) {
	clearTimeout(timer);
	timer = setTimeout(fitPageTables, delay == null ? 120 : delay);
}

export function installTableAutoFit(router) {
	if (installed) return;
	installed = true;
	const onRoute = () => {
		[120, 450, 1000, 1800].forEach(t => setTimeout(fitPageTables, t));
	};
	if (router && router.afterEach) {
		router.afterEach(() => onRoute());
	}
	window.addEventListener('resize', () => schedule(160));
	// 页签切换（仅 style/class 变化，不改 DOM 结构）后也重新计算
	document.addEventListener('click', () => schedule(220), true);
	// 数据异步加载/页签切换等 DOM 变化后补齐（防抖；高度不变时 fitOne 不会再次写入）
	if (typeof MutationObserver !== 'undefined') {
		observer = new MutationObserver(() => schedule(260));
		observer.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class'] });
	}
	onRoute();
}
