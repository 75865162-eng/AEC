<template>
	<el-button class='ic-btn' :title="title" @click="open">
		<setting-two theme="outline" size="16" :strokeWidth="3"/>
	</el-button>
	<el-dialog v-model="visible" :title="title" width="520px" class="aec-col-setting-dialog">
		<div class="acs-tip">开关控制列的显示/隐藏；拖动或点击箭头调整列顺序；仅影响当前页面，设置保存在本机浏览器。</div>
		<div class="acs-list">
			<!-- 固定列：始终显示、位置固定，不参与隐藏与排序 -->
			<div v-for="item in lockedList" :key="item.prop" class="acs-item is-locked">
				<span class="acs-handle" title="固定列不可移动"><lock class="acs-lock-icon"/></span>
				<span class="acs-label">{{ item.label }}</span>
				<el-tag size="small" type="info" effect="plain">固定列</el-tag>
			</div>
			<!-- 可配置列：拖拽排序 / 上下移动 / 显示开关 -->
			<draggable
				:list="draftFree"
				item-key="prop"
				handle=".acs-handle"
				animation="150"
				ghost-class="acs-ghost"
			>
				<template #item="{ element, index }">
					<div class="acs-item">
						<span class="acs-handle" title="拖动调整顺序"><drag theme="outline" size="16" fill="#9a9a9a" :strokeWidth="2"/></span>
						<span class="acs-label">{{ element.label }}</span>
						<el-button class="acs-move" link size="small" title="上移"
							:disabled="index === 0" @click="move(index, -1)">
							<arrow-up/>
						</el-button>
						<el-button class="acs-move" link size="small" title="下移"
							:disabled="index === draftFree.length - 1" @click="move(index, 1)">
							<arrow-down/>
						</el-button>
						<el-switch v-model="element.visible" size="small"/>
					</div>
				</template>
			</draggable>
			<div v-if="lockedList.length === 0 && draftFree.length === 0" class="acs-empty">当前页面没有可配置的列</div>
		</div>
		<template #footer>
			<span class="dialog-footer acs-footer">
				<el-button @click="reset">恢复默认</el-button>
				<span>
					<el-button @click="visible = false">取消</el-button>
					<el-button type="primary" @click="save">保存</el-button>
				</span>
			</span>
		</template>
	</el-dialog>
</template>

<script setup>
import { computed, ref } from 'vue';
import draggable from 'vuedraggable';
import { SettingTwo, Drag } from '@icon-park/vue-next';
import { Lock, ArrowUp, ArrowDown } from '@element-plus/icons-vue';

const props = defineProps({
	columns: { type: Array, default: () => [] },
	title: { type: String, default: '自定义列设置' }
});
const emit = defineEmits(['update:columns', 'reset']);

const visible = ref(false);
const draftFree = ref([]);

const lockedList = computed(() => props.columns.filter(c => c.locked));

function open() {
	// 每次打开基于当前生效配置制作草稿，取消不会影响已保存配置
	draftFree.value = props.columns.filter(c => !c.locked).map(c => ({ ...c }));
	visible.value = true;
}

function move(index, delta) {
	const target = index + delta;
	if (target < 0 || target >= draftFree.value.length) return;
	const list = draftFree.value;
	const [item] = list.splice(index, 1);
	list.splice(target, 0, item);
}

function save() {
	emit('update:columns', [...lockedList.value.map(c => ({ ...c })), ...draftFree.value.map(c => ({ ...c }))]);
	visible.value = false;
}

function reset() {
	emit('reset');
	visible.value = false;
}

defineExpose({ open });
</script>

<style>
.aec-col-setting-dialog .acs-tip {
	font-size: 12px;
	color: var(--el-text-color-secondary);
	line-height: 1.6;
	margin-bottom: 10px;
}
.aec-col-setting-dialog .acs-list {
	max-height: 56vh;
	overflow-y: auto;
	padding-right: 4px;
}
.aec-col-setting-dialog .acs-item {
	display: flex;
	align-items: center;
	gap: 8px;
	min-height: 36px;
	padding: 0 10px;
	margin-bottom: 6px;
	border: 1px solid var(--el-border-color-lighter);
	border-radius: 4px;
	background: var(--el-bg-color);
}
.aec-col-setting-dialog .acs-item:hover {
	border-color: var(--el-color-primary-light-5);
	background: var(--el-fill-color-lighter);
}
.aec-col-setting-dialog .acs-item.is-locked {
	color: var(--el-text-color-secondary);
	background: var(--el-fill-color-light);
}
.aec-col-setting-dialog .acs-handle {
	display: inline-flex;
	align-items: center;
	width: 18px;
	color: var(--el-text-color-secondary);
	cursor: grab;
}
.aec-col-setting-dialog .acs-item.is-locked .acs-handle {
	cursor: default;
}
.aec-col-setting-dialog .acs-lock-icon {
	width: 14px;
	height: 14px;
}
.aec-col-setting-dialog .acs-label {
	flex: 1;
	min-width: 0;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	font-size: 13px;
}
.aec-col-setting-dialog .acs-move {
	color: var(--el-text-color-regular);
	padding: 0 2px;
	margin-left: 0 !important;
}
.aec-col-setting-dialog .acs-ghost {
	opacity: 0.6;
	border-style: dashed;
	border-color: var(--el-color-primary);
	background: var(--el-color-primary-light-9);
}
.aec-col-setting-dialog .acs-empty {
	padding: 24px 0;
	text-align: center;
	font-size: 13px;
	color: var(--el-text-color-secondary);
}
.aec-col-setting-dialog .acs-footer {
	display: flex;
	justify-content: space-between;
	align-items: center;
	width: 100%;
}
</style>
