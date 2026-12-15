'use strict';

/* ======================================================================
 * AgentFlow 控制台（原生 JS 单页应用）
 * ==================================================================== */

const $ = (sel) => document.querySelector(sel);

const state = {
    meta: null,
    projects: [],
    project: null,
    runs: [],
    run: null,
    logs: [],
    lastLogId: 0,
    selectedStage: null,
    activeTab: 'logs',
    commits: [],
    builds: [],
    workspaceFiles: [],
    pollTimer: null,
    visible: 'home',
    approvalDraft: '',
    bannerSig: null
};

/* ---------------------------------------------------------------------- utils */

function esc(v) {
    return String(v == null ? '' : v).replace(/[&<>"']/g, (c) => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));
}

function pad(n) {
    return String(n).padStart(2, '0');
}

function fmtTime(iso) {
    if (!iso) return '-';
    const d = new Date(iso);
    if (isNaN(d.getTime())) return String(iso);
    return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function fmtClock(iso) {
    const d = new Date(iso);
    if (isNaN(d.getTime())) return '';
    return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function fmtSize(n) {
    if (n == null) return '';
    if (n < 1024) return n + ' B';
    if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB';
    return (n / 1024 / 1024).toFixed(2) + ' MB';
}

function duration(start, end) {
    if (!start || !end) return '';
    const ms = new Date(end) - new Date(start);
    if (isNaN(ms) || ms < 0) return '';
    const s = Math.round(ms / 1000);
    if (s < 60) return s + 's';
    return Math.floor(s / 60) + 'm ' + (s % 60) + 's';
}

const RUN_STATUS = {
    PENDING: {label: '排队中', cls: 'slate'},
    RUNNING: {label: '执行中', cls: 'blue', pulse: true},
    WAITING_APPROVAL: {label: '待审批', cls: 'amber'},
    COMPLETED: {label: '已完成', cls: 'green'},
    FAILED: {label: '失败', cls: 'red'},
    CANCELLED: {label: '已取消', cls: 'gray'}
};

const STAGE_STATUS = {
    PENDING: {label: '待执行', cls: 'slate'},
    RUNNING: {label: '执行中', cls: 'blue', pulse: true},
    SUCCEEDED: {label: '已完成', cls: 'green'},
    FAILED: {label: '失败', cls: 'red'}
};

function pill(map, key) {
    const s = map[key] || {label: key || '-', cls: 'slate'};
    return `<span class="pill pill-${s.cls}">${s.pulse ? '<span class="pulse"></span>' : ''}${esc(s.label)}</span>`;
}

let toastTimer = null;

function toast(msg, type) {
    const el = $('#toast');
    el.textContent = msg;
    el.className = 'toast' + (type ? ' ' + type : '');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add('hidden'), 3500);
}

async function api(path, options) {
    const opts = Object.assign({headers: {'Content-Type': 'application/json'}}, options || {});
    const res = await fetch(path, opts);
    const text = await res.text();
    let data = null;
    try {
        data = text ? JSON.parse(text) : null;
    } catch (e) {
        data = text;
    }
    if (!res.ok) {
        throw new Error((data && data.error) || ('请求失败 HTTP ' + res.status));
    }
    return data;
}

/* ---------------------------------------------------------------------- modal */

function openModal(title, html, wide) {
    $('#modal-title').textContent = title;
    $('#modal-body').innerHTML = html;
    $('#modal').className = 'modal' + (wide ? ' modal-wide' : '');
    $('#modal-mask').classList.remove('hidden');
}

function closeModal() {
    $('#modal-mask').classList.add('hidden');
    $('#modal-body').innerHTML = '';
}

/* ---------------------------------------------------------------------- meta & projects */

async function loadMeta() {
    state.meta = await api('/api/meta');
    const llm = state.meta.llm;
    const dotCls = llm.mock ? 'mock' : (llm.apiKeyConfigured ? '' : 'off');
    const llmState = llm.mock ? '模拟模式（未接真实模型）' : (llm.apiKeyConfigured ? '已配置' : '未配置 API Key');
    $('#meta-footer').innerHTML = `
        <div class="llm-badge"><span class="dot ${dotCls}"></span>LLM · ${esc(llm.provider)}</div>
        <div>模型：${esc(llm.model || '-')}（${llmState}）</div>
        <div style="font-size:11px;color:#94a3b8;word-break:break-all">工作区：${esc(state.meta.workspaceRoot)}</div>`;
    $('#home-pipeline').innerHTML = state.meta.stages.map((s, i) => `
        <div class="pp-step">
            <div class="pp-idx">${i + 1}</div>
            <div class="pp-label">${esc(s.label)}</div>
            <div class="pp-role">${esc(s.roleZh || s.role)}</div>
        </div>`).join('');
}

async function loadProjects() {
    state.projects = await api('/api/projects');
    renderProjectList();
}

function renderProjectList() {
    const el = $('#project-list');
    if (!state.projects.length) {
        el.innerHTML = '<div class="sidebar-empty">还没有项目，点击「＋ 新建」开始</div>';
        return;
    }
    el.innerHTML = state.projects.map((p) => `
        <div class="project-item ${state.project && state.project.id === p.id ? 'active' : ''}" data-id="${p.id}">
            <div class="p-name">${esc(p.name)}</div>
            <div class="p-meta">${esc(p.techStack || '')}</div>
        </div>`).join('');
    el.querySelectorAll('.project-item').forEach((node) => {
        node.onclick = () => selectProject(Number(node.dataset.id));
    });
}

function setView(name) {
    state.visible = name;
    ['home', 'project', 'run'].forEach((v) => {
        $('#view-' + v).classList.toggle('hidden', v !== name);
    });
    const main = $('.main');
    if (main) main.scrollTop = 0;
}

async function selectProject(id) {
    stopPolling();
    const p = state.projects.find((x) => x.id === id);
    if (!p) return;
    state.project = p;
    state.run = null;
    renderProjectList();
    renderProjectHeader();
    setView('project');
    $('#new-run-panel').classList.add('hidden');
    await loadRuns();
}

function renderProjectHeader() {
    const p = state.project;
    if (!p) return;
    $('#proj-name').textContent = p.name;
    $('#proj-desc').textContent = p.description || '暂无描述';
    const tags = [
        `<span class="tag">#${p.id}</span>`,
        `<span class="tag">${esc(p.techStack || '-')}</span>`,
        `<span class="tag">branch: ${esc(p.defaultBranch)}</span>`,
        `<span class="tag">repo: ${esc(p.repoPath || '-')}</span>`,
        `<span class="tag">CI: ${esc(p.ciType)}</span>`,
        p.remoteUrl ? `<span class="tag">remote: ${esc(p.remoteUrl)}</span>` : '<span class="tag">本地仓库</span>'
    ];
    $('#proj-meta').innerHTML = tags.join('');
}

async function loadRuns() {
    if (!state.project) return;
    state.runs = await api(`/api/projects/${state.project.id}/runs`);
    renderRuns();
}

function renderRuns() {
    const el = $('#run-list');
    $('#runs-count').textContent = state.runs.length ? `共 ${state.runs.length} 次运行` : '';
    if (!state.runs.length) {
        el.innerHTML = `<div class="empty-card">还没有流水线运行。<br/>点击右上角「＋ 新建流水线」，输入你的需求，让 Agent 团队开始工作。</div>`;
        return;
    }
    el.innerHTML = state.runs.map((r) => `
        <div class="run-card" data-id="${r.id}">
            <div class="run-card-top">
                <div class="run-card-title">${esc(r.title)}</div>
                ${pill(RUN_STATUS, r.status)}
            </div>
            <div class="run-card-meta">
                <span>#${r.id}</span>
                <span>${esc(r.branch || '')}</span>
                <span>审批：${esc(r.approvalMode)}</span>
                <span>创建：${fmtTime(r.createdAt)}</span>
                ${r.currentStageLabel && r.status !== 'COMPLETED' ? `<span>当前：${esc(r.currentStageLabel)}</span>` : ''}
            </div>
            <div class="run-card-stages">
                ${(r.stages || []).map((s) => {
                    const m = STAGE_STATUS[s.status] || {label: s.status, cls: 'slate'};
                    return `<span class="mini-stage pill-${m.cls}">${esc(s.label)} · ${esc(m.label)}</span>`;
                }).join('')}
            </div>
        </div>`).join('');
    el.querySelectorAll('.run-card').forEach((node) => {
        node.onclick = () => openRun(Number(node.dataset.id));
    });
}

/* ---------------------------------------------------------------------- new run */

function openNewRunPanel() {
    if (!state.project) return;
    const panel = $('#new-run-panel');
    panel.classList.remove('hidden');
    $('#run-title').value = '';
    $('#run-requirement').value = '';
    const wrap = $('#run-approval-modes');
    wrap.innerHTML = state.meta.approvalModes.map((m) => `
        <label class="radio-card ${m.code === 'KEY_GATES' ? 'selected' : ''}">
            <input type="radio" name="approvalMode" value="${m.code}" ${m.code === 'KEY_GATES' ? 'checked' : ''}/>${esc(m.label)}
        </label>`).join('');
    wrap.querySelectorAll('input').forEach((inp) => {
        inp.onchange = () => {
            wrap.querySelectorAll('.radio-card').forEach((c) => {
                c.classList.toggle('selected', c.querySelector('input').checked);
            });
        };
    });
    $('#run-requirement').focus();
    panel.scrollIntoView({behavior: 'smooth', block: 'nearest'});
}

async function submitRun() {
    const requirement = $('#run-requirement').value.trim();
    if (!requirement) {
        toast('请填写需求描述', 'error');
        return;
    }
    const modeEl = document.querySelector('input[name="approvalMode"]:checked');
    const btn = $('#btn-submit-run');
    btn.disabled = true;
    btn.textContent = '启动中…';
    try {
        const run = await api(`/api/projects/${state.project.id}/runs`, {
            method: 'POST',
            body: JSON.stringify({
                title: $('#run-title').value.trim(),
                requirement: requirement,
                approvalMode: modeEl ? modeEl.value : 'KEY_GATES'
            })
        });
        $('#new-run-panel').classList.add('hidden');
        toast('流水线已启动', 'success');
        await openRun(run.id, run);
        loadRuns().catch(() => {});
    } catch (e) {
        toast(e.message, 'error');
        loadRuns().catch(() => {});
    } finally {
        btn.disabled = false;
        btn.textContent = '启动流水线';
    }
}

/* ---------------------------------------------------------------------- run detail */

function pickDefaultStage(run) {
    const stages = run.stages || [];
    if (!stages.length) return null;
    const cur = stages.find((s) => s.stageCode === run.currentStage);
    if (cur && cur.status !== 'PENDING') return cur.stageCode;
    const active = [...stages].reverse().find((s) => s.status === 'SUCCEEDED' || s.status === 'FAILED' || s.status === 'RUNNING');
    if (active) return active.stageCode;
    return cur ? cur.stageCode : stages[0].stageCode;
}

async function openRun(runId, preloaded) {
    stopPolling();
    state.run = (preloaded && preloaded.stages) ? preloaded : await api(`/api/runs/${runId}`);
    state.logs = [];
    state.lastLogId = 0;
    state.commits = [];
    state.builds = [];
    state.workspaceFiles = [];
    state.approvalDraft = '';
    state.bannerSig = null;
    state.activeTab = 'logs';
    state.selectedStage = pickDefaultStage(state.run);
    setView('run');
    switchTab('logs', false);
    renderAll();
    await loadLogs().catch(() => {});
    loadCommits().catch(() => {});
    loadBuilds().catch(() => {});
    loadWorkspaceFiles().catch(() => {});
    schedulePoll();
}

function renderAll() {
    renderRunHeader();
    renderApprovalBanner();
    renderErrorBanner();
    renderStepper();
    renderStageDetail();
    if (state.activeTab === 'files') renderFiles();
    if (state.activeTab === 'git') renderCommits();
    if (state.activeTab === 'ci') renderCi();
}

function renderRunHeader() {
    const run = state.run;
    if (!run) return;
    $('#run-title').textContent = run.title;
    const holder = $('#run-status');
    if (holder) holder.outerHTML = `<span id="run-status">${pill(RUN_STATUS, run.status)}</span>`;
    $('#run-meta').innerHTML = `
        <span>运行 <b>#${run.id}</b></span>
        <span>项目 <b>${esc(run.projectName)}</b></span>
        <span>分支 <b style="font-family:var(--mono)">${esc(run.branch)}</b></span>
        <span>审批 <b>${esc(run.approvalModeLabel)}</b></span>
        <span>创建 <b>${fmtTime(run.createdAt)}</b></span>
        ${run.finishedAt ? `<span>结束 <b>${fmtTime(run.finishedAt)}</b></span>` : ''}`;
    renderRunActions();
}

function renderRunActions() {
    const run = state.run;
    const el = $('#run-actions');
    if (!run) return;
    let html = '';
    if (run.status === 'FAILED') {
        html += '<button class="btn btn-sm btn-primary" id="act-retry">↻ 重试失败阶段</button>';
    }
    if (run.status === 'PENDING' || run.status === 'RUNNING' || run.status === 'FAILED' || run.status === 'WAITING_APPROVAL') {
        html += '<button class="btn btn-sm btn-danger" id="act-cancel">⏹ 取消运行</button>';
    }
    el.innerHTML = html;
    const cancel = $('#act-cancel');
    if (cancel) cancel.onclick = doCancel;
    const retry = $('#act-retry');
    if (retry) retry.onclick = doRetry;
}

async function doCancel() {
    if (!window.confirm('确定取消这条流水线吗？')) return;
    try {
        const fresh = await api(`/api/runs/${state.run.id}/cancel`, {method: 'POST'});
        state.bannerSig = null;
        applyRunUpdate(fresh);
        toast('取消请求已提交');
        schedulePoll();
        loadRuns().catch(() => {});
    } catch (e) {
        toast(e.message, 'error');
    }
}

async function doRetry() {
    try {
        const fresh = await api(`/api/runs/${state.run.id}/retry`, {method: 'POST'});
        state.bannerSig = null;
        applyRunUpdate(fresh);
        toast('已重新开始失败阶段', 'success');
        schedulePoll();
        loadRuns().catch(() => {});
    } catch (e) {
        toast(e.message, 'error');
    }
}

function renderApprovalBanner() {
    const run = state.run;
    const el = $('#approval-banner');
    const pa = run && run.pendingApproval;
    if (!pa || run.status !== 'WAITING_APPROVAL') {
        el.classList.add('hidden');
        el.innerHTML = '';
        state.bannerSig = null;
        return;
    }
    const sig = [pa.stageCode, pa.nextStage, pa.attempt, run.status].join('|');
    if (state.bannerSig === sig && !el.classList.contains('hidden')) {
        return; // 保持用户正在输入的审批意见
    }
    state.bannerSig = sig;
    el.classList.remove('hidden');
    el.innerHTML = `
        <div class="banner-title">⏸ 「${esc(pa.stageLabel)}」已完成（第 ${pa.attempt} 次执行），等待你的审批</div>
        <div>审批通过后将进入「${esc(pa.nextStageLabel)}」阶段；如果不满意，可以填写修改意见打回重做。</div>
        ${pa.summary ? `<div class="banner-summary">${esc(pa.summary)}</div>` : ''}
        <div class="banner-actions">
            <textarea id="approval-comment" placeholder="审批意见（通过时可选；打回时必填修改意见）"></textarea>
            <button class="btn btn-success" id="btn-approve">✓ 通过</button>
            <button class="btn btn-warn" id="btn-reject">↩ 打回重做</button>
        </div>`;
    const ta = $('#approval-comment');
    ta.value = state.approvalDraft || '';
    ta.oninput = () => {
        state.approvalDraft = ta.value;
    };
    $('#btn-approve').onclick = () => doApprove(false);
    $('#btn-reject').onclick = () => doApprove(true);
}

async function doApprove(isReject) {
    const ta = $('#approval-comment');
    const text = (ta ? ta.value : '').trim();
    if (isReject && !text) {
        toast('打回重做必须填写修改意见', 'error');
        if (ta) ta.focus();
        return;
    }
    const runId = state.run.id;
    const btnApprove = $('#btn-approve');
    const btnReject = $('#btn-reject');
    if (btnApprove) btnApprove.disabled = true;
    if (btnReject) btnReject.disabled = true;
    try {
        let fresh;
        if (isReject) {
            fresh = await api(`/api/runs/${runId}/reject`, {method: 'POST', body: JSON.stringify({feedback: text})});
        } else {
            fresh = await api(`/api/runs/${runId}/approve`, {method: 'POST', body: JSON.stringify({comment: text})});
        }
        state.approvalDraft = '';
        state.bannerSig = null;
        state.selectedStage = pickDefaultStage(fresh);
        applyRunUpdate(fresh);
        toast(isReject ? '已打回，Agent 正在按意见返工' : '已通过，继续执行下一阶段', 'success');
        schedulePoll();
        loadRuns().catch(() => {});
    } catch (e) {
        toast(e.message, 'error');
        if (btnApprove) btnApprove.disabled = false;
        if (btnReject) btnReject.disabled = false;
        refreshRunSilently().catch(() => {});
    }
}

function renderErrorBanner() {
    const run = state.run;
    const el = $('#error-banner');
    if (run && run.status === 'FAILED' && run.errorMessage) {
        el.classList.remove('hidden');
        el.innerHTML = `
            <div class="banner-title">✘ 流水线执行失败</div>
            <div>${esc(run.errorMessage)}</div>
            <div style="margin-top:6px;font-size:12.5px">可在「实时日志」查看详细信息；排查后（例如检查 API Key / 网络 / 模型输出）点击「重试失败阶段」。</div>`;
    } else {
        el.classList.add('hidden');
        el.innerHTML = '';
    }
}

function renderStepper() {
    const run = state.run;
    const el = $('#stepper');
    if (!run) return;
    el.innerHTML = (run.stages || []).map((s, i) => {
        const cls = 'st-' + String(s.status).toLowerCase();
        const sel = s.stageCode === state.selectedStage ? ' selected' : '';
        return `
            <div class="step ${cls}${sel}" data-code="${s.stageCode}">
                <div class="step-head">
                    <span class="step-idx">${i + 1}</span>
                    ${pill(STAGE_STATUS, s.status)}
                </div>
                <div class="step-label">${esc(s.label)}</div>
                <div class="step-role">${esc(s.roleZh || s.role || '')}</div>
                <div class="step-foot">${s.attempt ? '第' + s.attempt + '次' : '—'}${s.commitId ? ' · ' + esc(s.commitId) : ''}</div>
            </div>`;
    }).join('');
    el.querySelectorAll('.step').forEach((node) => {
        node.onclick = () => {
            state.selectedStage = node.dataset.code;
            renderStepper();
            renderStageDetail();
        };
    });
}

function renderStageDetail() {
    const run = state.run;
    const el = $('#stage-detail');
    if (!run) return;
    const stages = run.stages || [];
    const s = stages.find((x) => x.stageCode === state.selectedStage) || stages[0];
    if (!s) {
        el.innerHTML = '';
        return;
    }
    const files = (run.artifacts || []).filter((a) => a.stageCode === s.stageCode);
    const dur = duration(s.startedAt, s.finishedAt);
    el.innerHTML = `
        <div class="sd-head">
            <h3>阶段 ${s.orderIndex + 1} · ${esc(s.label)}</h3>
            ${pill(STAGE_STATUS, s.status)}
            <span class="muted" style="font-size:12px">${esc(s.roleZh || '')} / ${esc(s.role || '')}</span>
            ${s.attempt ? `<span class="tag">第 ${s.attempt} 次执行</span>` : ''}
            ${dur ? `<span class="tag">耗时 ${dur}</span>` : ''}
            ${s.commitId ? `<span class="tag">commit ${esc(s.commitId)}</span>` : ''}
        </div>
        ${s.summary ? `<div class="sd-summary">${esc(s.summary)}</div>`
        : '<div class="muted" style="font-size:13px;margin-bottom:8px">尚未产出阶段总结。</div>'}
        ${s.feedback ? `<div class="sd-feedback">↩ 返工意见：${esc(s.feedback)}</div>` : ''}
        ${s.errorMessage ? `<div class="sd-error">${esc(s.errorMessage)}</div>` : ''}
        ${files.length ? `<div class="muted" style="font-size:12.5px;margin-bottom:4px">本阶段产出文件（点击查看内容）：</div>
            <div class="sd-files">${files.map((f) => `<span class="chip" data-artifact="${f.id}">📄 ${esc(f.path)}</span>`).join('')}</div>` : ''}`;
    el.querySelectorAll('.chip[data-artifact]').forEach((c) => {
        c.onclick = () => viewArtifact(Number(c.dataset.artifact));
    });
}

/* ---------------------------------------------------------------------- logs */

async function loadLogs() {
    if (!state.run) return;
    const runId = state.run.id;
    const logs = await api(`/api/runs/${runId}/logs?afterId=${state.lastLogId}`);
    if (!state.run || state.run.id !== runId) return;
    if (!logs.length) {
        if (!state.logs.length) renderLogs();
        return;
    }
    state.logs.push(...logs);
    state.lastLogId = logs[logs.length - 1].id;
    renderLogs();
}

function renderLogs() {
    const el = $('#log-list');
    if (!state.logs.length) {
        el.innerHTML = '<div class="log-empty">暂无日志，流水线启动后日志会实时出现在这里…</div>';
        return;
    }
    const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 90;
    el.innerHTML = state.logs.map((l) => `
        <div class="log-row">
            <span class="log-time">${fmtClock(l.createdAt)}</span>
            <span class="log-stage">${esc(l.stageLabel || '系统')}</span>
            <span class="log-msg lv-${esc(l.level)}">${esc(l.message)}</span>
        </div>`).join('');
    if (nearBottom) el.scrollTop = el.scrollHeight;
}

/* ---------------------------------------------------------------------- tabs */

function switchTab(tab, lazy) {
    state.activeTab = tab;
    document.querySelectorAll('.tabs .tab').forEach((t) => {
        t.classList.toggle('active', t.dataset.tab === tab);
    });
    ['logs', 'files', 'git', 'ci'].forEach((t) => {
        $('#panel-' + t).classList.toggle('hidden', t !== tab);
    });
    if (tab === 'files') {
        renderFiles();
        if (lazy !== false) loadWorkspaceFiles().catch(() => {});
    } else if (tab === 'git') {
        renderCommits();
        if (lazy !== false) loadCommits().catch(() => {});
    } else if (tab === 'ci') {
        renderCi();
        if (lazy !== false) loadBuilds().catch(() => {});
    }
}

/* ---------------------------------------------------------------------- files */

function renderFiles() {
    const el = $('#file-list');
    const run = state.run;
    if (!run) return;
    const artifacts = run.artifacts || [];
    let html = `<div class="file-group-title">阶段产物快照（共 ${artifacts.length} 个文件，点击查看）</div>`;
    if (!artifacts.length) {
        html += '<div class="muted" style="font-size:13px">暂无产物文件</div>';
    } else {
        html += artifacts.map((a) => `
            <div class="file-row" data-artifact="${a.id}">
                <span class="file-stage">${esc(a.stageLabel)}</span>
                <span class="file-path">${esc(a.path)}</span>
                <span class="file-size">${fmtSize(a.size)}</span>
            </div>`).join('');
    }
    html += `<div class="file-group-title">工作区当前文件（共 ${state.workspaceFiles.length} 个，点击查看）</div>`;
    if (!state.workspaceFiles.length) {
        html += '<div class="muted" style="font-size:13px">暂无文件</div>';
    } else {
        html += state.workspaceFiles.map((f) => `
            <div class="file-row" data-file="${esc(f.path)}">
                <span class="file-path">${esc(f.path)}</span>
                <span class="file-size">${fmtSize(f.size)}</span>
            </div>`).join('');
    }
    el.innerHTML = html;
    el.querySelectorAll('.file-row[data-artifact]').forEach((n) => {
        n.onclick = () => viewArtifact(Number(n.dataset.artifact));
    });
    el.querySelectorAll('.file-row[data-file]').forEach((n) => {
        n.onclick = () => viewWorkspaceFile(n.dataset.file);
    });
}

async function loadWorkspaceFiles() {
    if (!state.run) return;
    state.workspaceFiles = await api(`/api/runs/${state.run.id}/files`);
    if (state.activeTab === 'files') renderFiles();
}

async function viewArtifact(id) {
    openModal('加载中…', '<div class="muted">正在读取文件内容…</div>', true);
    try {
        const a = await api(`/api/artifacts/${id}`);
        const stage = state.meta ? (state.meta.stages.find((s) => s.code === a.stageCode) || {}) : {};
        openModal(a.path,
            `<div class="hint" style="margin-bottom:8px">阶段：${esc(stage.label || a.stageCode)} · 第 ${a.attempt} 次产出</div>
             <pre>${esc(a.content || '')}</pre>`, true);
    } catch (e) {
        openModal('读取失败', `<div class="muted">${esc(e.message)}</div>`, true);
    }
}

async function viewWorkspaceFile(path) {
    openModal(path, '<div class="muted">正在读取…</div>', true);
    try {
        const r = await api(`/api/runs/${state.run.id}/files/content?path=${encodeURIComponent(path)}`);
        openModal(r.path, `<pre>${esc(r.content || '')}</pre>`, true);
    } catch (e) {
        openModal(path, `<div class="muted">${esc(e.message)}</div>`, true);
    }
}

/* ---------------------------------------------------------------------- git */

async function loadCommits() {
    if (!state.run) return;
    state.commits = await api(`/api/runs/${state.run.id}/git/commits`);
    if (state.activeTab === 'git') renderCommits();
}

function renderCommits() {
    const el = $('#commit-list');
    if (!state.commits.length) {
        el.innerHTML = '<div class="muted">暂无提交记录。每个阶段完成后会自动提交到运行分支。</div>';
        return;
    }
    el.innerHTML = state.commits.map((c) => {
        let ts = '';
        if (c.timestamp) {
            try {
                ts = fmtTime(new Date(c.timestamp).toISOString());
            } catch (e) {
                ts = '';
            }
        }
        return `
            <div class="commit-row">
                <span class="commit-hash">${esc(c.shortId)}</span>
                <div style="flex:1;min-width:0">
                    <div class="commit-msg">${esc(c.message)}</div>
                    <div class="commit-meta">${esc(c.author)} · ${ts}</div>
                </div>
            </div>`;
    }).join('');
}

/* ---------------------------------------------------------------------- CI */

async function loadBuilds() {
    if (!state.run) return;
    state.builds = await api(`/api/runs/${state.run.id}/ci/builds`);
    if (state.activeTab === 'ci') renderCi();
}

function renderCi() {
    const el = $('#ci-panel');
    const run = state.run;
    if (!run) return;
    const busy = run.status === 'PENDING' || run.status === 'RUNNING';
    el.innerHTML = `
        <div class="ci-actions">
            <button class="btn btn-primary btn-sm" id="ci-local" ${busy ? 'disabled' : ''}>▶ 运行本地构建（mvn test）</button>
            <button class="btn btn-sm" id="ci-remote">☁ 触发远程 CI</button>
            <button class="btn btn-sm" id="ci-push">⬆ 推送分支到远程</button>
        </div>
        <div class="hint" style="margin-bottom:12px">
            本地构建：在运行分支的工作区执行 <code>mvn -B -ntp test</code> 并记录完整输出（流水线执行中不可用）。<br/>
            远程 CI：使用项目设置中的 ciType / ciConfig 触发 GitHub Actions / GitLab CI / Jenkins。<br/>
            推送分支：把运行分支推送到项目配置的远程仓库（需先配置 remoteUrl）。
        </div>
        <div id="build-list"></div>`;
    $('#ci-local').onclick = doLocalBuild;
    $('#ci-remote').onclick = doRemoteCi;
    $('#ci-push').onclick = doPush;

    const bl = $('#build-list');
    if (!state.builds.length) {
        bl.innerHTML = '<div class="muted" style="font-size:13px">还没有构建记录。</div>';
        return;
    }
    const buildStatus = {
        RUNNING: {label: '构建中', cls: 'blue', pulse: true},
        SUCCESS: {label: '成功', cls: 'green'},
        FAILED: {label: '失败', cls: 'red'},
        ERROR: {label: '异常', cls: 'red'}
    };
    bl.innerHTML = state.builds.map((b) => {
        const st = buildStatus[b.status] || {label: b.status, cls: 'slate'};
        return `
            <div class="build-card">
                <div class="build-head">
                    <b>构建 #${b.id}</b>
                    <span class="pill pill-${st.cls}">${st.pulse ? '<span class="pulse"></span>' : ''}${st.label}</span>
                    <span class="file-stage">${esc(b.trigger)}</span>
                    ${b.exitCode != null ? `<span class="tag">exit ${b.exitCode}</span>` : ''}
                    <span class="muted" style="font-size:12px">${fmtTime(b.startedAt)}${b.finishedAt ? ' → ' + fmtTime(b.finishedAt) : ''}</span>
                </div>
                <div class="build-cmd">${esc(b.command || '')}</div>
                ${b.output ? `<pre class="build-output">${esc(b.output)}</pre>` : ''}
            </div>`;
    }).join('');
}

async function doLocalBuild() {
    try {
        await api(`/api/runs/${state.run.id}/ci/build`, {method: 'POST'});
        toast('本地构建已启动');
        await loadBuilds();
        schedulePoll();
    } catch (e) {
        toast(e.message, 'error');
    }
}

async function doRemoteCi() {
    try {
        const b = await api(`/api/runs/${state.run.id}/ci/trigger`, {method: 'POST'});
        if (b.status === 'SUCCESS') {
            toast('远程 CI 已触发', 'success');
        } else {
            toast('远程 CI 触发失败：' + (b.output || ''), 'error');
        }
        await loadBuilds();
    } catch (e) {
        toast(e.message, 'error');
    }
}

async function doPush() {
    try {
        const r = await api(`/api/runs/${state.run.id}/push`, {method: 'POST'});
        toast(r.message, 'success');
        loadCommits().catch(() => {});
    } catch (e) {
        toast(e.message, 'error');
    }
}

/* ---------------------------------------------------------------------- polling */

function stopPolling() {
    if (state.pollTimer) {
        clearTimeout(state.pollTimer);
        state.pollTimer = null;
    }
}

function isRunActive(run) {
    if (!run) return false;
    if (['PENDING', 'RUNNING', 'WAITING_APPROVAL'].includes(run.status)) return true;
    if (run.latestCiBuild && run.latestCiBuild.status === 'RUNNING') return true;
    return state.builds.some((b) => b.status === 'RUNNING');
}

function schedulePoll() {
    stopPolling();
    if (!state.run || state.visible !== 'run') return;
    state.pollTimer = setTimeout(async () => {
        try {
            await refreshRunSilently();
        } catch (e) {
            /* 忽略瞬时网络错误 */
        }
        schedulePoll();
    }, 1500);
}

async function refreshRunSilently() {
    if (!state.run || state.visible !== 'run') return;
    const runId = state.run.id;
    const fresh = await api(`/api/runs/${runId}`);
    if (!state.run || state.run.id !== runId) return;

    const prev = state.run;
    const prevStatus = prev.status;
    const prevStageSig = JSON.stringify((prev.stages || []).map((s) => [s.status, s.attempt, s.commitId]));
    const prevBuildStatus = prev.latestCiBuild ? prev.latestCiBuild.status : null;
    state.run = fresh;

    renderRunHeader();
    renderApprovalBanner();
    renderErrorBanner();
    renderStepper();
    renderStageDetail();
    await loadLogs().catch(() => {});

    const newStageSig = JSON.stringify((fresh.stages || []).map((s) => [s.status, s.attempt, s.commitId]));
    if (prevStageSig !== newStageSig) {
        loadCommits().catch(() => {});
        loadBuilds().catch(() => {});
        loadWorkspaceFiles().catch(() => {});
    }
    const newBuildStatus = fresh.latestCiBuild ? fresh.latestCiBuild.status : null;
    if (prevBuildStatus !== newBuildStatus) {
        loadBuilds().catch(() => {});
    }

    if (prevStatus !== fresh.status) {
        if (fresh.status === 'WAITING_APPROVAL') {
            state.selectedStage = pickDefaultStage(fresh);
            renderStepper();
            renderStageDetail();
        }
        if (fresh.status === 'COMPLETED') toast('流水线全部阶段已完成 🎉', 'success');
        if (fresh.status === 'FAILED') toast('流水线执行失败，请查看日志与错误信息', 'error');
        if (fresh.status === 'CANCELLED') toast('流水线已取消');
        if (state.project) loadRuns().catch(() => {});
    }
    if (state.activeTab === 'files') renderFiles();
    if (state.activeTab === 'git') renderCommits();
    if (state.activeTab === 'ci') renderCi();
}

function applyRunUpdate(fresh) {
    state.run = fresh;
    state.bannerSig = null;
    renderAll();
    loadLogs().catch(() => {});
    loadCommits().catch(() => {});
    loadBuilds().catch(() => {});
    loadWorkspaceFiles().catch(() => {});
}

/* ---------------------------------------------------------------------- project modals */

function openNewProjectModal() {
    resetStackPicker();
    openModal('新建项目', `
        <div class="form-row">
            <label>项目名称 <span class="req">*</span></label>
            <input id="np-name" placeholder="例如：订单中心" maxlength="100"/>
        </div>
        <div class="form-row">
            <label>项目描述</label>
            <textarea id="np-desc" rows="2" placeholder="一句话说明项目背景"></textarea>
        </div>
        <div class="form-row">
            <label for="np-stack-search">技术栈约束（可选）</label>
            <div class="ms" id="np-stack-ms">
                <div class="ms-control" id="np-stack-control">
                    <div class="ms-chips" id="np-stack-chips"></div>
                    <input id="np-stack-search" class="ms-input" autocomplete="off"
                           placeholder="留空则由架构设计阶段自主选型；点击/输入可模糊搜索并多选"/>
                </div>
                <div class="ms-dropdown hidden" id="np-stack-dropdown">
                    <div class="ms-status" id="np-stack-status"></div>
                    <div class="ms-options" id="np-stack-options"></div>
                </div>
            </div>
            <div class="hint">下拉打开时会联网查询当前主流的开发框架（GitHub 热门），支持模糊搜索与多选；列表里没有的可直接输入后按回车或点「添加自定义」。留空表示完全交给架构设计阶段自主选型。</div>
        </div>
        <div class="form-row">
            <label>远程仓库 URL（可选，留空则初始化一个本地空仓库）</label>
            <input id="np-remote" placeholder="https://github.com/you/repo.git"/>
        </div>
        <div class="form-row">
            <label>仓库访问令牌（可选，私有仓库用）</label>
            <input id="np-token" type="password" placeholder="ghp_xxx / glpat-xxx"/>
        </div>
        <div class="form-row">
            <label>远程 CI 类型（可选，后续可在项目设置中修改）</label>
            <select id="np-citype">
                <option value="NONE">暂不配置</option>
                <option value="GITHUB_ACTIONS">GitHub Actions</option>
                <option value="GITLAB_CI">GitLab CI</option>
                <option value="JENKINS">Jenkins</option>
            </select>
        </div>
        <div class="form-row">
            <label>CI 配置 JSON（可选）</label>
            <textarea id="np-ciconfig" rows="3" placeholder='{"owner":"you","repo":"repo","workflow":"ci.yml","ref":"main","token":"ghp_xxx"}'></textarea>
        </div>
        <div class="modal-actions">
            <button class="btn" id="np-cancel">取消</button>
            <button class="btn btn-primary" id="np-submit">创建项目</button>
        </div>`);
    $('#np-cancel').onclick = closeModal;
    bindStackPicker();
    $('#np-submit').onclick = async () => {
        const name = $('#np-name').value.trim();
        if (!name) {
            toast('请填写项目名称', 'error');
            return;
        }
        const techStack = stackPicker.selected.join(', ');
        if (techStack.length > 500) {
            toast('技术栈约束过长（最多 500 字符），请减少选择项', 'error');
            return;
        }
        const body = {
            name: name,
            description: $('#np-desc').value.trim(),
            techStack: techStack,
            remoteUrl: $('#np-remote').value.trim(),
            remoteToken: $('#np-token').value.trim(),
            ciType: $('#np-citype').value,
            ciConfig: $('#np-ciconfig').value.trim()
        };
        const btn = $('#np-submit');
        btn.disabled = true;
        btn.textContent = '创建中…';
        try {
            const p = await api('/api/projects', {method: 'POST', body: JSON.stringify(body)});
            closeModal();
            toast('项目已创建，git 仓库已初始化', 'success');
            await loadProjects();
            await selectProject(p.id);
        } catch (e) {
            toast(e.message, 'error');
            btn.disabled = false;
            btn.textContent = '创建项目';
        }
    };
}

/* -------------------- 技术栈约束：多选 + 模糊搜索下拉（打开时联网查询主流框架） -------------------- */

const stackPicker = {
    selected: [],
    options: [],
    filtered: [],
    loaded: false,
    loading: false,
    error: null,
    remoteUsed: false,
    open: false,
    activeIdx: -1
};

function resetStackPicker() {
    stackPicker.selected = [];
    stackPicker.options = [];
    stackPicker.filtered = [];
    stackPicker.loaded = false;
    stackPicker.loading = false;
    stackPicker.error = null;
    stackPicker.remoteUsed = false;
    stackPicker.open = false;
    stackPicker.activeIdx = -1;
}

function bindStackPicker() {
    const search = $('#np-stack-search');
    if (!search) return;
    renderStackChips();
    search.addEventListener('focus', () => openStackDropdown());
    search.addEventListener('click', () => openStackDropdown());
    search.addEventListener('input', () => {
        stackPicker.activeIdx = -1;
        renderStackOptions();
    });
    search.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') {
            if (stackPicker.open) {
                e.stopPropagation();
                closeStackDropdown();
            }
        } else if (e.key === 'Enter') {
            e.preventDefault();
            commitStackInput();
        } else if (e.key === 'Backspace' && !search.value && stackPicker.selected.length) {
            stackPicker.selected.pop();
            renderStackChips();
            renderStackOptions();
        } else if (e.key === 'ArrowDown') {
            e.preventDefault();
            moveStackActive(1);
        } else if (e.key === 'ArrowUp') {
            e.preventDefault();
            moveStackActive(-1);
        }
    });
}

function openStackDropdown() {
    const dd = $('#np-stack-dropdown');
    const ms = $('#np-stack-ms');
    if (!dd || !ms) return;
    stackPicker.open = true;
    dd.classList.remove('hidden');
    ms.classList.add('open');
    if (!stackPicker.loaded && !stackPicker.loading) {
        loadStackOptions();
    }
    renderStackOptions();
}

function closeStackDropdown() {
    const dd = $('#np-stack-dropdown');
    const ms = $('#np-stack-ms');
    stackPicker.open = false;
    if (dd) dd.classList.add('hidden');
    if (ms) ms.classList.remove('open');
}

async function loadStackOptions() {
    stackPicker.loading = true;
    stackPicker.error = null;
    renderStackOptions();
    try {
        const r = await api('/api/meta/tech-stack-options');
        stackPicker.options = r.items || [];
        stackPicker.remoteUsed = !!r.remoteUsed;
        stackPicker.loaded = true;
    } catch (e) {
        stackPicker.error = e.message || '请求失败';
    } finally {
        stackPicker.loading = false;
        renderStackOptions();
    }
}

/** 顺序子序列匹配（容忍缩写/漏字，如 sprng → spring） */
function stackSubsequence(haystack, token) {
    let i = 0;
    for (let k = 0; k < haystack.length && i < token.length; k++) {
        if (haystack.charAt(k) === token.charAt(i)) i++;
    }
    return i === token.length;
}

/**
 * 模糊搜索 + 相关度排序：
 * 每个词要么命中全文子串（名称/分类/描述/语言），要么命中「名称」的顺序子序列；
 * 排序：名称包含 > 全文包含 > 名称子序列，同档保持原顺序。
 */
function filterStackOptions(options, query) {
    const q = String(query || '').trim().toLowerCase();
    if (!q) return options.slice();
    const tokens = q.split(/\s+/).filter(Boolean);
    const scored = [];
    options.forEach((o, idx) => {
        const name = String(o.name || '').toLowerCase();
        const hay = `${o.name || ''} ${o.category || ''} ${o.description || ''} ${o.language || ''}`.toLowerCase();
        const hit = tokens.every((t) => hay.includes(t) || stackSubsequence(name, t));
        if (!hit) return;
        const score = name.includes(q) ? 0 : (hay.includes(q) ? 1 : 2);
        scored.push({o: o, idx: idx, score: score});
    });
    scored.sort((a, b) => a.score - b.score || a.idx - b.idx);
    return scored.map((x) => x.o);
}

function renderStackChips() {
    const el = $('#np-stack-chips');
    if (!el) return;
    el.innerHTML = stackPicker.selected.map((name) =>
        `<span class="ms-chip">${esc(name)}<button type="button" data-chip="${esc(name)}" title="移除">×</button></span>`).join('');
    el.querySelectorAll('button[data-chip]').forEach((b) => {
        b.addEventListener('mousedown', (e) => e.preventDefault());
        b.addEventListener('click', (e) => {
            e.preventDefault();
            e.stopPropagation();
            toggleStackOption(b.dataset.chip);
        });
    });
}

function toggleStackOption(name) {
    if (!name) return;
    const i = stackPicker.selected.indexOf(name);
    if (i >= 0) {
        stackPicker.selected.splice(i, 1);
    } else {
        if (stackPicker.selected.length >= 20) {
            toast('最多选择 20 项', 'error');
            return;
        }
        stackPicker.selected.push(name);
    }
    const input = $('#np-stack-search');
    if (input) input.value = '';
    stackPicker.activeIdx = -1;
    renderStackChips();
    renderStackOptions();
    if (input) input.focus();
}

function addStackCustom() {
    const input = $('#np-stack-search');
    if (!input) return;
    const v = (input.value || '').trim();
    if (!v) return;
    if (v.length > 60) {
        toast('单个技术栈名称过长（最多 60 字符）', 'error');
        return;
    }
    if (!stackPicker.selected.includes(v)) {
        if (stackPicker.selected.length >= 20) {
            toast('最多选择 20 项', 'error');
            return;
        }
        stackPicker.selected.push(v);
    }
    input.value = '';
    stackPicker.activeIdx = -1;
    renderStackChips();
    renderStackOptions();
    input.focus();
}

function commitStackInput() {
    const input = $('#np-stack-search');
    if (!input) return;
    const q = (input.value || '').trim();
    if (!q) return;
    const exact = stackPicker.filtered.find((o) => o.name.toLowerCase() === q.toLowerCase());
    if (exact) {
        toggleStackOption(exact.name);
    } else if (stackPicker.filtered.length) {
        toggleStackOption(stackPicker.filtered[0].name);
    } else {
        addStackCustom();
    }
}

function moveStackActive(delta) {
    if (!stackPicker.open) openStackDropdown();
    const len = (stackPicker.filtered || []).length;
    if (!len) return;
    stackPicker.activeIdx = Math.max(0, Math.min(len - 1, stackPicker.activeIdx + delta));
    renderStackOptions();
}

function renderStackOptions() {
    const statusEl = $('#np-stack-status');
    const listEl = $('#np-stack-options');
    if (!statusEl || !listEl) return;
    if (stackPicker.loading) {
        statusEl.textContent = '正在联网查询当前主流的开发框架…';
        listEl.innerHTML = '<div class="ms-empty">加载中…</div>';
        return;
    }
    if (stackPicker.error) {
        statusEl.textContent = '加载失败：' + stackPicker.error;
        listEl.innerHTML = '';
        return;
    }
    statusEl.textContent = stackPicker.remoteUsed
        ? `共 ${stackPicker.options.length} 个选项 · 已联网更新当前热门框架 · 支持模糊搜索与多选`
        : `共 ${stackPicker.options.length} 个选项 · 使用内置列表（在线查询不可用） · 支持模糊搜索与多选`;

    const input = $('#np-stack-search');
    const q = input ? input.value.trim() : '';
    const filtered = filterStackOptions(stackPicker.options, q);
    stackPicker.filtered = filtered;

    const rows = filtered.map((o, idx) => {
        const sel = stackPicker.selected.includes(o.name);
        const desc = [o.language, o.description].filter(Boolean).join(' · ');
        const star = o.stars ? `★ ${o.stars}` : '';
        const active = idx === stackPicker.activeIdx ? ' active' : '';
        return `<div class="ms-option${sel ? ' selected' : ''}${active}" data-name="${esc(o.name)}">
            <span class="ms-check">${sel ? '✓' : ''}</span>
            <span class="ms-opt-main">
                <span class="ms-opt-name">${esc(o.name)}</span>
                <span class="ms-opt-cat">${esc(o.category || '')}</span>
                ${desc ? `<span class="ms-opt-desc">${esc(desc)}</span>` : ''}
            </span>
            <span class="ms-opt-star">${esc(star)}</span>
        </div>`;
    });
    if (q && !filtered.some((o) => o.name.toLowerCase() === q.toLowerCase()) && !stackPicker.selected.includes(q)) {
        rows.push(`<div class="ms-option ms-custom" data-custom="1"><span class="ms-check">＋</span><span class="ms-opt-main"><span class="ms-opt-name">添加自定义：${esc(q)}</span></span></div>`);
    }
    if (!rows.length) {
        rows.push('<div class="ms-empty">没有匹配的框架；可直接输入后按回车或点「添加自定义」</div>');
    }
    listEl.innerHTML = rows.join('');
    listEl.querySelectorAll('.ms-option').forEach((node) => {
        // 注意：mousedown 只负责阻止输入框失焦，真正的选择放在 click 里：
        // 若在 mousedown 就重渲染列表，节点会在按下/抬起之间被替换，浏览器会把 click 落到遮罩上误关弹窗
        node.addEventListener('mousedown', (e) => e.preventDefault());
        node.addEventListener('click', (e) => {
            e.preventDefault();
            if (node.dataset.custom) addStackCustom();
            else toggleStackOption(node.dataset.name);
        });
    });
    const activeEl = listEl.querySelector('.ms-option.active');
    if (activeEl && activeEl.scrollIntoView) activeEl.scrollIntoView({block: 'nearest'});
}

function openEditProjectModal() {
    const p = state.project;
    if (!p) return;
    openModal('CI / 仓库设置 · ' + p.name, `
        <div class="form-row">
            <label>远程仓库 URL</label>
            <input id="ep-remote" value="${esc(p.remoteUrl || '')}" placeholder="https://github.com/you/repo.git"/>
        </div>
        <div class="form-row">
            <label>访问令牌（留空表示保持不变）</label>
            <input id="ep-token" type="password" placeholder="${p.hasRemoteToken ? '已配置，留空保持不变' : '未配置'}"/>
        </div>
        <div class="form-row">
            <label>远程 CI 类型</label>
            <select id="ep-citype">
                ${['NONE', 'GITHUB_ACTIONS', 'GITLAB_CI', 'JENKINS'].map((t) => `<option value="${t}" ${p.ciType === t ? 'selected' : ''}>${t}</option>`).join('')}
            </select>
        </div>
        <div class="form-row">
            <label>CI 配置 JSON</label>
            <textarea id="ep-ciconfig" rows="4" placeholder='{"owner":"you","repo":"repo","workflow":"ci.yml","ref":"main","token":"ghp_xxx"}'>${esc(p.ciConfig || '')}</textarea>
            <div class="hint">GITHUB_ACTIONS: {"owner","repo","workflow","ref","token"} · GITLAB_CI: {"baseUrl","projectId","ref","token"} · JENKINS: {"jobUrl","token"}</div>
        </div>
        <div class="modal-actions">
            <button class="btn" id="ep-cancel">取消</button>
            <button class="btn btn-primary" id="ep-submit">保存</button>
        </div>`);
    $('#ep-cancel').onclick = closeModal;
    $('#ep-submit').onclick = async () => {
        const body = {
            remoteUrl: $('#ep-remote').value.trim(),
            ciType: $('#ep-citype').value,
            ciConfig: $('#ep-ciconfig').value.trim()
        };
        const token = $('#ep-token').value.trim();
        if (token) body.remoteToken = token;
        try {
            await api(`/api/projects/${p.id}`, {method: 'PUT', body: JSON.stringify(body)});
            closeModal();
            toast('项目设置已保存', 'success');
            await loadProjects();
            state.project = state.projects.find((x) => x.id === p.id) || p;
            renderProjectHeader();
            renderProjectList();
        } catch (e) {
            toast(e.message, 'error');
        }
    };
}

/* ---------------------------------------------------------------------- init & bindings */

function bind() {
    $('#modal-close').onclick = closeModal;
    $('#modal-mask').addEventListener('click', (e) => {
        if (e.target.id === 'modal-mask') closeModal();
    });
    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') closeModal();
    });
    document.addEventListener('mousedown', (e) => {
        const ms = $('#np-stack-ms');
        if (ms && stackPicker.open && !ms.contains(e.target)) closeStackDropdown();
    });

    $('#btn-new-project').onclick = openNewProjectModal;
    $('#btn-home-new-project').onclick = openNewProjectModal;
    $('#btn-new-run').onclick = openNewRunPanel;
    $('#btn-cancel-run').onclick = () => $('#new-run-panel').classList.add('hidden');
    $('#btn-submit-run').onclick = submitRun;
    $('#btn-edit-project').onclick = openEditProjectModal;
    $('#btn-back').onclick = () => {
        if (state.project) selectProject(state.project.id);
        else setView('home');
    };
    document.querySelectorAll('.tabs .tab').forEach((t) => {
        t.onclick = () => switchTab(t.dataset.tab);
    });
}

async function init() {
    bind();
    try {
        await loadMeta();
        await loadProjects();
        if (state.projects.length) {
            await selectProject(state.projects[0].id);
        } else {
            setView('home');
        }
    } catch (e) {
        toast('初始化失败：' + e.message, 'error');
    }
}

init();
