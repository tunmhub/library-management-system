(() => {
  const state = {
    token: localStorage.getItem('lib_token') || '',
    user: null,
    activeTab: 'dashboard',
    dashboard: null,
    settings: {
      default_borrow_days: 30,
      max_renew_times: 1,
      daily_fine_rate: '0.10'
    }
  };

  function hasPerm(perm) {
    if (!state.user) return false;
    const set = String(state.user.permissions || '').split(',').map((s) => s.trim().toUpperCase());
    return set.includes('ALL') || set.includes(perm.toUpperCase());
  }

  function isSuperAdmin() {
    return state.user && state.user.role === 'ADMIN' && hasPerm('ALL');
  }

  async function withLock(btn, fn) {
    if (btn && btn.disabled) return;
    if (btn) btn.disabled = true;
    try {
      return await fn();
    } finally {
      if (btn) btn.disabled = false;
    }
  }

  const $ = (sel) => document.querySelector(sel);
  const $$ = (sel) => Array.from(document.querySelectorAll(sel));

  function toast(msg, type = 'ok') {
    const box = document.createElement('div');
    box.className = `toast ${type}`;
    box.textContent = msg;
    $('#toast-container').appendChild(box);
    setTimeout(() => box.remove(), 3400);
  }

  function esc(v) {
    return String(v ?? '').replace(/[&<>"']/g, (c) => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));
  }

  async function api(url, opts = {}) {
    const headers = Object.assign({}, opts.headers || {});
    if (state.token) headers['Authorization'] = `Bearer ${state.token}`;
    if (opts.json !== undefined) {
      headers['Content-Type'] = 'application/json; charset=UTF-8';
      opts.body = JSON.stringify(opts.json);
    }
    const resp = await fetch(url, { method: opts.method || 'GET', headers, body: opts.body });
    const data = await resp.json().catch(() => ({ ok: false, message: '服务器响应格式异常' }));
    if (!resp.ok || !data.ok) {
      if (resp.status === 401 && state.token && !url.includes('/auth/login')) {
        doLocalLogout();
      }
      throw new Error(data.message || `请求失败 (${resp.status})`);
    }
    return data.data;
  }

  function openModal(title, html, onReady) {
    $('#modal-title').textContent = title;
    $('#modal-body').innerHTML = html;
    $('#modal-backdrop').classList.remove('hidden');
    if (onReady) onReady($('#modal-body'));
  }

  function closeModal() {
    $('#modal-backdrop').classList.add('hidden');
  }

  function statusTag(status) {
    const map = {
      AVAILABLE: ['在馆可借', 'tag-green'],
      BORROWED: ['已借出', 'tag-blue'],
      DAMAGED: ['已损毁', 'tag-yellow'],
      LOST: ['已丢失', 'tag-red'],
      NORMAL: ['正常', 'tag-green'],
      FROZEN: ['挂失冻结', 'tag-red'],
      RETURNED: ['已归还', 'tag-gray'],
      OVERDUE: ['已逾期', 'tag-red'],
      ACTIVE: ['正常', 'tag-green'],
      LOCKED: ['已锁定', 'tag-yellow'],
      DISABLED: ['已禁用', 'tag-red'],
      ADMIN: ['管理员', 'tag-blue'],
      READER: ['普通读者', 'tag-gray']
    };
    const [label, cls] = map[status] || [status, 'tag-gray'];
    return `<span class="tag ${cls}">${esc(label)}</span>`;
  }

  // ==================== 登录与会话 ====================

  function showLogin() {
    $('#login-view').classList.remove('hidden');
    $('#app-view').classList.add('hidden');
  }

  function showApp() {
    const isAdmin = state.user.role === 'ADMIN';
    const superAdmin = isSuperAdmin();
    $('#login-view').classList.add('hidden');
    $('#app-view').classList.remove('hidden');
    $('#current-user-name').textContent = state.user.displayName;
    $('#current-user-id').textContent = state.user.username;
    $('#user-avatar').textContent = state.user.displayName.slice(0, 1);
    $('#sidebar-role-badge').textContent = superAdmin ? '系统管理员端' : (isAdmin ? '馆藏管理员端' : '普通读者端');
    $('#topbar-role-pill').textContent = isAdmin ? `${superAdmin ? '全部权限 (ALL)' : '受限馆员权限'} · MySQL 8.0` : `读者卡号：${state.user.readerCardNo}`;

    $$('.admin-only').forEach((el) => el.classList.toggle('hidden', !isAdmin));
    $$('.super-admin-only').forEach((el) => el.classList.toggle('hidden', !superAdmin));
    switchTab('dashboard');
  }

  function doLocalLogout() {
    state.token = '';
    state.user = null;
    localStorage.removeItem('lib_token');
    showLogin();
  }

  async function initSession() {
    if (!state.token) {
      showLogin();
      return;
    }
    try {
      state.user = await api('/api/auth/me');
      showApp();
    } catch {
      doLocalLogout();
    }
  }

  // ==================== Tab 切换 ====================

  const TAB_META = {
    dashboard: ['首页概览', '实时馆藏指标、首屏快捷借还与预警摘要'],
    books: ['馆藏图书检索与管理', '支持书名、作者、分类、出版社、库存数量、最后借阅时间 6 维度检索与损毁/丢失台账'],
    readers: ['读者档案与借书卡管理', '新读者开户自动分配 8 位卡号、挂失解冻、滞纳金缴清与 Excel/CSV 批量导入'],
    borrows: ['借阅记录与核销台账', '借书登记、还书核销、续借顺延 30 天、滞纳金核算与 Excel/CSV 清单导出'],
    alerts: ['预警与提醒中心', '还书到期提醒、超期未还跟进、图书低库存补购报警与阈值配置'],
    admin: ['系统与安全管理', '用户访问权限、SQL 数据库备份恢复、SHA-256 哈希链操作日志与 JVM 监控']
  };

  async function switchTab(tab) {
    state.activeTab = tab;
    $$('.nav-item').forEach((btn) => btn.classList.toggle('active', btn.dataset.tab === tab));
    $$('.tab-panel').forEach((p) => p.classList.toggle('hidden', p.id !== `tab-${tab}`));
    const [title, sub] = TAB_META[tab] || [tab, ''];
    $('#page-title').textContent = title;
    $('#page-subtitle').textContent = sub;

    try {
      if (tab === 'dashboard') await loadDashboard();
      if (tab === 'books') await loadBooks();
      if (tab === 'readers') await loadReaders();
      if (tab === 'borrows') await loadBorrows();
      if (tab === 'alerts') await loadAlerts();
      if (tab === 'admin') await loadAdmin();
    } catch (err) {
      toast(err.message, 'err');
    }
  }

  // ==================== 1. 首页仪表盘 ====================

  async function loadDashboard() {
    const data = await api('/api/dashboard');
    state.dashboard = data;
    if (data.settings) {
      state.settings = {
        ...state.settings,
        ...data.settings,
        default_borrow_days: Number(data.settings.default_borrow_days || 30),
        max_renew_times: Number(data.settings.max_renew_times ?? 1)
      };
      const daysInput = $('#quick-borrow-days');
      if (daysInput) daysInput.value = state.settings.default_borrow_days;
      const borrowHint = $('#quick-borrow-hint');
      if (borrowHint) borrowHint.textContent = `默认借期 ${state.settings.default_borrow_days} 天 · 自动核验欠费与逾期`;
    }
    const isAdmin = state.user.role === 'ADMIN';
    $('#admin-dashboard-block').classList.toggle('hidden', !isAdmin);
    $('#reader-dashboard-block').classList.toggle('hidden', isAdmin);

    const a = data.alerts || { overdue: [], dueSoon: [], lowStock: [], thresholds: { dueSoonDays: 3, lowStockThreshold: 2 } };
    const alertBadge = $('#nav-alert-badge');
    if (alertBadge) {
      const alertTotal = (a.overdue ? a.overdue.length : 0)
        + (a.dueSoon ? a.dueSoon.length : 0)
        + (isAdmin && a.lowStock ? a.lowStock.length : 0);
      alertBadge.textContent = String(alertTotal);
      alertBadge.classList.toggle('hidden', alertTotal <= 0);
    }

    if (isAdmin) {
      const c = data.counts;
      const rateText = state.settings.daily_fine_rate || '0.10';
      $('#kpi-grid').innerHTML = `
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">馆藏总册数 / 书目</span>
            <span class="kpi-badge cobalt"><svg class="ico" viewBox="0 0 24 24"><path d="M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H20v20H6.5a2.5 2.5 0 0 1 0-5H20"/></svg></span>
          </div>
          <div class="kpi-value-row">
            <span class="kpi-num">${c.totalBooks}</span>
            <span class="kpi-unit">/ ${c.bookTitles}种</span>
          </div>
          <div class="kpi-sub teal">当前可借 ${c.availableBooks} 册</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">注册读者人数</span>
            <span class="kpi-badge teal"><svg class="ico" viewBox="0 0 24 24"><path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/></svg></span>
          </div>
          <div class="kpi-value-row">
            <span class="kpi-num">${c.totalReaders}</span>
            <span class="kpi-unit">人</span>
          </div>
          <div class="kpi-sub">累计借阅记录 ${c.totalBorrowRecords} 笔</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">当前在借 / 已逾期</span>
            <span class="kpi-badge rose"><svg class="ico" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/></svg></span>
          </div>
          <div class="kpi-value-row">
            <span class="kpi-num">${c.activeBorrows}</span>
            <span class="kpi-unit ${c.overdueBorrows > 0 ? 'rose' : ''}">/ ${c.overdueBorrows}逾期</span>
          </div>
          <div class="kpi-sub">滞纳金默认 ${esc(rateText)} 元/天</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">低库存 / 损毁丢失</span>
            <span class="kpi-badge amber"><svg class="ico" viewBox="0 0 24 24"><path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z"/><path d="M12 9v4"/><path d="M12 17h.01"/></svg></span>
          </div>
          <div class="kpi-value-row">
            <span class="kpi-num">${a.lowStock.length}</span>
            <span class="kpi-unit amber">/ ${c.damagedOrLost}异常</span>
          </div>
          <div class="kpi-sub">可在馆藏与预警中心处理</div>
        </div>
      `;

      const maxTimes = Math.max(1, ...data.hotBooks.map((b) => b.borrowTimes));
      $('#hot-books-list').innerHTML = data.hotBooks.slice(0, 6).map((b, idx) => `
        <div class="rank-row ${idx === 0 ? 'is-top1' : ''}">
          <div class="rank-title-cell">
            <span class="rank-num ${idx === 0 ? 'top1' : ''}">#${idx + 1}</span>
            <span class="rank-book-title" title="${esc(b.title)}">${esc(b.title)}</span>
          </div>
          <div class="rank-author" title="${esc(b.author)}">${esc(b.author)}</div>
          <div class="rank-track"><div class="rank-fill" style="width:${Math.max(12, (b.borrowTimes / maxTimes) * 100)}%"></div></div>
          <div class="rank-count">${b.borrowTimes} 次</div>
        </div>
      `).join('');

      $('#dashboard-alert-summary').innerHTML = `
        <div class="alert-item ${a.overdue.length ? 'danger' : ''}">
          <div class="alert-item-head"><span class="dot dot-danger"></span>超期未还：${a.overdue.length} 笔</div>
          <p class="alert-item-desc">${a.overdue.length ? `最长已逾期 ${a.overdue[0].actualOverdueDays} 天 · ${esc(a.overdue[0].readerName)} - 《${esc(a.overdue[0].bookTitle)}》` : '当前无超期未还记录'}</p>
        </div>
        <div class="alert-item ${a.dueSoon.length ? 'warn' : ''}">
          <div class="alert-item-head"><span class="dot dot-warn"></span>${a.thresholds.dueSoonDays} 天内即将到期：${a.dueSoon.length} 笔</div>
          <p class="alert-item-desc">${a.dueSoon.length ? `最近到期：${esc(a.dueSoon[0].readerName)} 的《${esc(a.dueSoon[0].bookTitle)}》（剩余 ${a.dueSoon[0].daysLeft} 天）` : '近期无到期图书'}</p>
        </div>
        <div class="alert-item ${a.lowStock.length ? 'info' : ''}">
          <div class="alert-item-head"><span class="dot dot-cobalt"></span>低库存预警（&lt;${a.thresholds.lowStockThreshold}册）：${a.lowStock.length} 种</div>
          <p class="alert-item-desc">${a.lowStock.slice(0, 3).map((b) => `《${esc(b.title)}》(余${b.availableCount})`).join('、') || '库存充足'}</p>
        </div>
      `;
    } else {
      const p = data.myProfile || {};
      const myBorrows = data.myBorrows || [];
      const activeCnt = myBorrows.filter((r) => r.status === 'BORROWED' || r.status === 'OVERDUE').length;
      const unpaid = Number(p.unpaidFine || 0);
      $('#reader-kpi-grid').innerHTML = `
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">我的借书卡号</span>
            <span class="kpi-badge cobalt"><svg class="ico" viewBox="0 0 24 24"><rect width="20" height="14" x="2" y="5" rx="2"/><line x1="2" x2="22" y1="10" y2="10"/></svg></span>
          </div>
          <div class="kpi-value-row"><span class="kpi-num mono-sm">${esc(p.cardNo)}</span></div>
          <div class="kpi-sub">${esc(p.department)} · ${statusTag(p.status)}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">当前在借图书</span>
            <span class="kpi-badge teal"><svg class="ico" viewBox="0 0 24 24"><path d="M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H20v20H6.5a2.5 2.5 0 0 1 0-5H20"/></svg></span>
          </div>
          <div class="kpi-value-row"><span class="kpi-num">${activeCnt}</span><span class="kpi-unit">册</span></div>
          <div class="kpi-sub">累计借阅 ${p.totalBorrowCount || 0} 次</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">待缴滞纳金</span>
            <span class="kpi-badge ${unpaid > 0 ? 'rose' : 'teal'}"><svg class="ico" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"/><path d="M12 6v12"/><path d="M8 10h8"/><path d="M8 14h8"/></svg></span>
          </div>
          <div class="kpi-value-row"><span class="kpi-num" style="color:${unpaid > 0 ? 'var(--danger)' : 'var(--secondary)'}">¥${unpaid.toFixed(2)}</span></div>
          <div class="kpi-sub ${unpaid > 0 ? 'rose' : 'teal'}">${unpaid > 0 ? '请至服务台结清' : '信用良好'}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">临期 / 逾期提醒</span>
            <span class="kpi-badge amber"><svg class="ico" viewBox="0 0 24 24"><path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9"/><path d="M10.3 21a1.94 1.94 0 0 0 3.4 0"/></svg></span>
          </div>
          <div class="kpi-value-row">
            <span class="kpi-num">${a.dueSoon.length}</span>
            <span class="kpi-unit ${a.overdue.length > 0 ? 'rose' : 'amber'}">/ ${a.overdue.length}逾期</span>
          </div>
          <div class="kpi-sub">请按期归还或申请续借</div>
        </div>
      `;
      $('#reader-home-borrows').innerHTML = renderBorrowTable(myBorrows);
    }
  }

  // ==================== 2. 馆藏图书 ====================

  async function loadBooks() {
    const form = $('#book-search-form');
    const qs = new URLSearchParams(new FormData(form)).toString();
    const books = await api(`/api/books?${qs}`);
    const isAdmin = state.user.role === 'ADMIN';

    $('#books-table-wrap').innerHTML = books.length ? `
      <table>
        <thead>
          <tr>
            <th>图书编号</th><th>图书名称 / ISBN</th><th>作者</th><th>出版社及联系</th>
            <th>分类</th><th>书架位置</th><th>可借/总量</th><th>状态</th>
            ${isAdmin ? '<th>最后借阅 / 备注</th><th>操作</th>' : ''}
          </tr>
        </thead>
        <tbody>
          ${books.map((b) => `
            <tr>
              <td class="mono">${esc(b.bookNo)}</td>
              <td><strong>${esc(b.title)}</strong><div class="muted mono">${esc(b.isbn)}</div></td>
              <td>${esc(b.author)}</td>
              <td>${esc(b.publisher)}<div class="muted">${esc(b.publisherContact)}</div></td>
              <td><span class="tag tag-gray">${esc(b.category)}</span></td>
              <td>${esc(b.shelfLocation)}</td>
              <td class="mono"><strong>${b.availableCount}</strong> / ${b.totalCount}</td>
              <td>${statusTag(b.status)}</td>
              ${isAdmin ? `
                <td><div class="muted">${esc(b.lastBorrowedAt || '从未借出')}</div>${b.statusRemark ? `<div class="muted" style="color:#b45309">${esc(b.statusRemark)}</div>` : ''}</td>
                <td>
                  <div class="row-actions">
                    <button class="btn btn-xs btn-warning" data-book-status="${esc(b.bookNo)}" data-cur="${esc(b.status)}">损毁/丢失</button>
                  </div>
                </td>
              ` : ''}
            </tr>
          `).join('')}
        </tbody>
      </table>
    ` : '<p class="muted">没有找到符合条件的馆藏图书。</p>';
  }

  // ==================== 3. 读者管理 ====================

  async function loadReaders() {
    const qs = new URLSearchParams(new FormData($('#reader-search-form'))).toString();
    const readers = await api(`/api/readers?${qs}`);
    $('#readers-table-wrap').innerHTML = readers.length ? `
      <table>
        <thead>
          <tr>
            <th>8位卡号</th><th>姓名</th><th>联系电话</th><th>所属单位/班级</th>
            <th>注册日期</th><th>累计借阅</th><th>未缴滞纳金</th><th>状态</th><th>操作</th>
          </tr>
        </thead>
        <tbody>
          ${readers.map((r) => `
            <tr>
              <td class="mono nowrap"><strong>${esc(r.cardNo)}</strong></td>
              <td class="nowrap">${esc(r.name)}</td>
              <td class="mono nowrap">${esc(r.phone)}</td>
              <td class="nowrap">${esc(r.department)}</td>
              <td class="mono nowrap">${esc(r.registerDate)}</td>
              <td class="mono nowrap">${r.totalBorrowCount}</td>
              <td class="mono nowrap" style="color:${Number(r.unpaidFine) > 0 ? '#dc2626' : '#059669'}">¥${Number(r.unpaidFine).toFixed(2)}</td>
              <td class="nowrap">${statusTag(r.status)}</td>
              <td class="nowrap">
                <div class="row-actions">
                  <button class="btn btn-xs btn-ghost" data-reader-edit="${esc(r.cardNo)}"
                    data-name="${esc(r.name)}" data-phone="${esc(r.phone)}"
                    data-idno="${esc(r.idNumber || '')}" data-dept="${esc(r.department || '')}">编辑</button>
                  ${r.status === 'NORMAL'
                    ? `<button class="btn btn-xs btn-danger" data-reader-toggle="${esc(r.cardNo)}" data-next="FROZEN">挂失冻结</button>`
                    : `<button class="btn btn-xs btn-success" data-reader-toggle="${esc(r.cardNo)}" data-next="NORMAL">补卡解冻</button>`}
                  ${Number(r.unpaidFine) > 0
                    ? `<button class="btn btn-xs btn-primary" data-reader-pay="${esc(r.cardNo)}">缴清滞纳金</button>`
                    : ''}
                </div>
              </td>
            </tr>
          `).join('')}
        </tbody>
      </table>
    ` : '<p class="muted">暂无读者记录。</p>';
  }

  // ==================== 4. 借阅记录 ====================

  function renderBorrowTable(list) {
    if (!list.length) return '<p class="muted">暂无借阅记录。</p>';
    const isAdmin = state.user.role === 'ADMIN';
    const canRenew = isAdmin ? hasPerm('BORROW_MANAGE') : hasPerm('RENEW_SELF');
    const maxRenew = Number(state.settings.max_renew_times ?? 1);
    const extendDays = Number(state.settings.default_borrow_days || 30);
    return `
      <table>
        <thead>
          <tr>
            <th>单号</th><th>读者</th><th>图书</th><th>借书日期</th><th>应还日期</th>
            <th>归还日期</th><th>续借</th><th>逾期/滞纳金</th><th>状态</th><th>操作</th>
          </tr>
        </thead>
        <tbody>
          ${list.map((r) => `
            <tr>
              <td class="mono nowrap">#${r.id}</td>
              <td class="nowrap"><strong>${esc(r.readerName)}</strong><div class="muted mono">${esc(r.readerCardNo)}</div></td>
              <td><strong>${esc(r.bookTitle)}</strong><div class="muted mono">${esc(r.bookNo)}</div></td>
              <td class="mono nowrap">${esc(r.borrowDate)}</td>
              <td class="mono nowrap">${esc(r.dueDate)}</td>
              <td class="mono nowrap">${esc(r.returnDate || '-')}</td>
              <td class="mono nowrap">${r.renewCount} / ${maxRenew}</td>
              <td class="mono nowrap">${r.overdueDays}天 / ¥${Number(r.fineAmount || 0).toFixed(2)}</td>
              <td class="nowrap">${statusTag(r.status)}</td>
              <td class="nowrap">
                <div class="row-actions">
                  ${canRenew && r.status === 'BORROWED' && r.renewCount < maxRenew
                    ? `<button class="btn btn-xs btn-primary" data-renew-id="${r.id}">续借+${extendDays}天</button>` : ''}
                  ${isAdmin && hasPerm('BORROW_MANAGE') && (r.status === 'BORROWED' || r.status === 'OVERDUE')
                    ? `<button class="btn btn-xs btn-success" data-quick-return-book="${esc(r.bookNo)}" data-quick-return-card="${esc(r.readerCardNo)}">归还</button>` : ''}
                </div>
              </td>
            </tr>
          `).join('')}
        </tbody>
      </table>
    `;
  }

  async function loadBorrows() {
    const qs = new URLSearchParams(new FormData($('#borrow-search-form'))).toString();
    const list = await api(`/api/borrows?${qs}`);
    $('#borrows-table-wrap').innerHTML = renderBorrowTable(list);
  }

  // ==================== 5. 预警中心 ====================

  async function loadAlerts() {
    const data = await api('/api/alerts');
    $('#alert-last-scan').textContent = `后台定时线程上次扫描：${data.lastScanTime || '已运行'}`;
    if (isSuperAdmin() && state.dashboard?.settings) {
      const s = state.dashboard.settings;
      const f = $('#settings-form');
      ['due_soon_days', 'low_stock_threshold', 'overdue_alert_days', 'daily_fine_rate', 'default_borrow_days', 'max_renew_times'].forEach((k) => {
        if (f.elements[k] && s[k] !== undefined) f.elements[k].value = s[k];
      });
    }
    $('#alert-due-soon').innerHTML = data.dueSoon.length
      ? `<div class="alert-list">${data.dueSoon.map((i) => `
          <div class="alert-item warn">
            <div class="alert-item-head"><span class="dot dot-warn"></span>《${esc(i.bookTitle)}》</div>
            <p class="alert-item-desc">读者：${esc(i.readerName)} (${esc(i.readerCardNo)}) · 应还：${esc(i.dueDate)}（剩 ${i.daysLeft} 天）</p>
          </div>`).join('')}</div>`
      : '<p class="muted">暂无临近到期图书。</p>';

    $('#alert-overdue').innerHTML = data.overdue.length
      ? `<div class="alert-list">${data.overdue.map((i) => `
          <div class="alert-item danger">
            <div class="alert-item-head"><span class="dot dot-danger"></span>《${esc(i.bookTitle)}》 已逾期 ${i.actualOverdueDays} 天</div>
            <p class="alert-item-desc">读者：${esc(i.readerName)} (${esc(i.readerPhone || i.readerCardNo)}) · 预计滞纳金 ¥${Number(i.fineAmount || 0).toFixed(2)}</p>
          </div>`).join('')}</div>`
      : '<p class="muted">暂无超期未还记录。</p>';

    $('#alert-low-stock').innerHTML = data.lowStock.length
      ? `<div class="alert-list">${data.lowStock.map((b) => `
          <div class="alert-item info">
            <div class="alert-item-head"><span class="dot dot-cobalt"></span>《${esc(b.title)}》 仅余 ${b.availableCount} / ${b.totalCount} 册</div>
            <p class="alert-item-desc">编号：${esc(b.bookNo)} · 架位：${esc(b.shelfLocation)}</p>
          </div>`).join('')}</div>`
      : '<p class="muted">当前馆藏库存充足。</p>';
  }

  // ==================== 6. 系统与安全管理 ====================

  async function loadAdmin() {
    const [backups, runtime, users, logs] = await Promise.all([
      api('/api/admin/backups'),
      api('/api/admin/runtime'),
      api('/api/admin/users'),
      api('/api/admin/logs?limit=40')
    ]);

    $('#backups-table-wrap').innerHTML = backups.length ? `
      <table>
        <thead><tr><th>备份文件名</th><th>大小</th><th>操作</th></tr></thead>
        <tbody>
          ${backups.map((b) => `
            <tr>
              <td class="mono perm-cell">${esc(b.fileName)}</td>
              <td class="mono nowrap">${(b.sizeBytes / 1024).toFixed(1)} KB</td>
              <td class="nowrap"><button class="btn btn-xs btn-warning" data-restore-file="${esc(b.fileName)}">恢复此备份</button></td>
            </tr>`).join('')}
        </tbody>
      </table>
    ` : '<p class="muted">尚未生成备份，点击右上角按钮立即创建 SQL 备份。</p>';

    $('#runtime-info-box').innerHTML = `
      <div class="kv-row"><span class="kv-key">JDK 版本</span><span class="kv-val mono">${esc(runtime.javaVersion)} (${esc(runtime.javaVendor)})</span></div>
      <div class="kv-row"><span class="kv-key">操作系统</span><span class="kv-val">${esc(runtime.osName)} / ${esc(runtime.osArch)}</span></div>
      <div class="kv-row"><span class="kv-key">MySQL 版本</span><span class="kv-val mono">${esc(runtime.mysqlVersion)}</span></div>
      <div class="kv-row"><span class="kv-key">JVM 堆内存</span><span class="kv-val mono">已用 ${runtime.heapUsedMB} MB / 分配 ${runtime.heapTotalMB} MB / 上限 ${runtime.heapMaxMB} MB</span></div>
      <div class="kv-row"><span class="kv-key">JDBC 连接池</span><span class="kv-val mono">上限 ${runtime.poolMaxSize} · 当前空闲 ${runtime.poolIdleCount}</span></div>
      <div class="kv-row"><span class="kv-key">JVM 启动参数</span><span class="kv-val mono">${esc((runtime.jvmArgs || []).join(' ') || '默认参数')}</span></div>
      <div class="kv-row"><span class="kv-key">线程池 / 预警扫描</span><span class="kv-val mono">${runtime.workerThreads} 线程 · ${esc(runtime.lastAlertScan)}</span></div>
    `;

    $('#users-table-wrap').innerHTML = `
      <table>
        <thead><tr><th>账号</th><th>姓名</th><th>角色</th><th>权限列表</th><th>状态</th><th>操作</th></tr></thead>
        <tbody>
          ${users.map((u) => `
            <tr>
              <td class="mono nowrap">${esc(u.username)}</td>
              <td class="nowrap">${esc(u.displayName)}</td>
              <td class="nowrap">${statusTag(u.role)}</td>
              <td class="mono muted perm-cell">${esc(u.permissions)}</td>
              <td class="nowrap">${statusTag(u.status)}</td>
              <td class="nowrap">
                <button class="btn btn-xs btn-ghost" data-edit-user="${esc(u.username)}"
                  data-role="${esc(u.role)}" data-perms="${esc(u.permissions)}" data-status="${esc(u.status)}">权限配置</button>
              </td>
            </tr>`).join('')}
        </tbody>
      </table>
    `;

    $('#logs-table-wrap').innerHTML = `
      <table>
        <thead><tr><th>时间</th><th>操作人</th><th>动作</th><th>详情</th><th>SHA-256 哈希链摘要</th></tr></thead>
        <tbody>
          ${logs.map((l) => `
            <tr>
              <td class="mono nowrap">${esc(l.createdAt)}</td>
              <td class="mono nowrap">${esc(l.operator)}</td>
              <td class="nowrap"><span class="tag tag-blue">${esc(l.action)}</span></td>
              <td>${esc(l.detail)}</td>
              <td class="mono muted nowrap" title="${esc(l.integrityHash)}">${esc(String(l.integrityHash).slice(0, 16))}…</td>
            </tr>`).join('')}
        </tbody>
      </table>
    `;
  }

  // ==================== 全局事件绑定 ====================

  $('#login-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    $('#login-error').classList.add('hidden');
    try {
      const data = await api('/api/auth/login', {
        method: 'POST',
        json: {
          username: $('#login-username').value.trim(),
          password: $('#login-password').value
        }
      });
      state.token = data.token;
      state.user = data.user;
      localStorage.setItem('lib_token', data.token);
      toast(`欢迎回来，${data.user.displayName}！`);
      showApp();
    } catch (err) {
      $('#login-error').textContent = err.message;
      $('#login-error').classList.remove('hidden');
    }
  });

  $('#btn-login-clear').addEventListener('click', () => {
    $('#login-username').value = '';
    $('#login-password').value = '';
    $('#login-error').classList.add('hidden');
  });

  const btnTogglePwd = $('#btn-toggle-pwd');
  if (btnTogglePwd) {
    btnTogglePwd.addEventListener('click', () => {
      const pwd = $('#login-password');
      pwd.type = pwd.type === 'password' ? 'text' : 'password';
    });
  }

  $$('.chip').forEach((chip) => {
    chip.addEventListener('click', () => {
      $('#login-username').value = chip.dataset.user;
      $('#login-password').value = chip.dataset.pass;
    });
  });

  $('#btn-logout').addEventListener('click', async () => {
    try { await api('/api/auth/logout', { method: 'POST' }); } catch {}
    doLocalLogout();
    toast('已安全退出系统');
  });

  $('#btn-open-pwd').addEventListener('click', () => {
    openModal('修改登录密码', `
      <form id="pwd-form" class="stack-form">
        <div class="field"><label>原密码</label><input name="oldPassword" type="password" required /></div>
        <div class="field"><label>新密码（不少于 6 位）</label><input name="newPassword" type="password" minlength="6" required /></div>
        <div class="field"><label>重复新密码</label><input name="confirmPassword" type="password" minlength="6" required /></div>
        <div class="row-actions"><button type="submit" class="btn btn-primary">保存新密码</button><button type="button" class="btn btn-ghost" id="m-cancel">放弃</button></div>
      </form>
    `, (body) => {
      body.querySelector('#m-cancel').onclick = closeModal;
      body.querySelector('#pwd-form').onsubmit = async (ev) => {
        ev.preventDefault();
        try {
          await api('/api/auth/password', { method: 'POST', json: Object.fromEntries(new FormData(ev.target)) });
          toast('密码修改成功，旧会话已吊销，请使用新密码重新登录');
          closeModal();
          doLocalLogout();
        } catch (err) { toast(err.message, 'err'); }
      };
    });
  });

  $$('.nav-item').forEach((btn) => btn.addEventListener('click', () => switchTab(btn.dataset.tab)));
  $('#btn-refresh-all').addEventListener('click', () => switchTab(state.activeTab));
  $('#modal-close').addEventListener('click', closeModal);
  $('#modal-backdrop').addEventListener('click', (e) => {
    if (e.target === $('#modal-backdrop')) closeModal();
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && !$('#modal-backdrop').classList.contains('hidden')) closeModal();
  });

  // 首屏快捷借书（防双击连击）
  $('#quick-borrow-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = e.target.querySelector('button[type="submit"]');
    await withLock(btn, async () => {
      try {
        const fd = Object.fromEntries(new FormData(e.target));
        const rec = await api('/api/borrows/borrow', { method: 'POST', json: fd });
        toast(`借书成功！单号 #${rec.id}，应还日期 ${rec.dueDate}`);
        e.target.reset();
        e.target.elements.borrowDays.value = state.settings.default_borrow_days || 30;
        await loadDashboard();
      } catch (err) { toast(err.message, 'err'); }
    });
  });

  // 首屏快捷还书（防双击连击）
  $('#quick-return-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = e.target.querySelector('button[type="submit"]');
    await withLock(btn, async () => {
      try {
        const f = e.target;
        const rec = await api('/api/borrows/return', {
          method: 'POST',
          json: {
            bookNo: f.elements.bookNo.value.trim(),
            readerCardNo: f.elements.readerCardNo.value.trim(),
            payImmediately: f.elements.payImmediately.checked
          }
        });
        toast(`还书成功！${rec.remark}`);
        f.reset();
        f.elements.payImmediately.checked = true;
        await loadDashboard();
      } catch (err) { toast(err.message, 'err'); }
    });
  });

  // 图书检索与新书入库
  $('#book-search-form').addEventListener('submit', (e) => { e.preventDefault(); loadBooks(); });
  $('#btn-book-reset').addEventListener('click', () => { $('#book-search-form').reset(); loadBooks(); });
  $('#btn-open-add-book').addEventListener('click', () => {
    openModal('新书入库登记', `
      <form id="add-book-form" class="stack-form">
        <div class="field"><label>图书名称</label><input name="title" required /></div>
        <div class="field"><label>作者姓名</label><input name="author" required /></div>
        <div class="inline-form-grid">
          <div class="field"><label>出版社</label><input name="publisher" required /></div>
          <div class="field"><label>出版社联系方式</label><input name="publisherContact" placeholder="如 010-88379001" /></div>
        </div>
        <div class="inline-form-grid">
          <div class="field"><label>分类</label>
            <select name="category"><option>计算机</option><option>文学类</option><option>科技类</option><option>教辅类</option><option>历史类</option></select>
          </div>
          <div class="field"><label>ISBN</label><input name="isbn" required /></div>
        </div>
        <div class="inline-form-grid">
          <div class="field"><label>书架位置</label><input name="shelfLocation" placeholder="如 A区-02架-3层" required /></div>
          <div class="field"><label>入库数量</label><input name="totalCount" type="number" min="1" value="3" required /></div>
        </div>
        <button type="submit" class="btn btn-primary">确认入库（自动生成10位编号）</button>
      </form>
    `, (body) => {
      body.querySelector('#add-book-form').onsubmit = async (ev) => {
        ev.preventDefault();
        try {
          const b = await api('/api/books', { method: 'POST', json: Object.fromEntries(new FormData(ev.target)) });
          toast(`新书入库成功！编号：${b.bookNo}`);
          closeModal();
          loadBooks();
        } catch (err) { toast(err.message, 'err'); }
      };
    });
  });

  // 读者开户与导入
  $('#reader-search-form').addEventListener('submit', (e) => { e.preventDefault(); loadReaders(); });
  $('#btn-open-add-reader').addEventListener('click', () => {
    openModal('新读者开户', `
      <form id="add-reader-form" class="stack-form">
        <div class="field"><label>读者姓名</label><input name="name" required /></div>
        <div class="field"><label>联系电话</label><input name="phone" required placeholder="11位手机号" /></div>
        <div class="field"><label>证件号码（身份证/学生证）</label><input name="idNumber" /></div>
        <div class="field"><label>所属单位/班级</label><input name="department" placeholder="如 计算机2403班" /></div>
        <button type="submit" class="btn btn-primary">开户（自动生成8位卡号，默认密码123456）</button>
      </form>
    `, (body) => {
      body.querySelector('#add-reader-form').onsubmit = async (ev) => {
        ev.preventDefault();
        try {
          const r = await api('/api/readers', { method: 'POST', json: Object.fromEntries(new FormData(ev.target)) });
          toast(`开户成功！8位借书卡号：${r.cardNo}`);
          closeModal();
          loadReaders();
        } catch (err) { toast(err.message, 'err'); }
      };
    });
  });

  $('#input-import-readers').addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    try {
      const res = await api('/api/readers/import', { method: 'POST', body: file });
      toast(`批量导入完成：成功 ${res.importedCount} 人，跳过 ${res.skippedCount} 行`);
      loadReaders();
    } catch (err) { toast(err.message, 'err'); }
    e.target.value = '';
  });

  // 借阅搜索、滞纳金试算、报表导出
  $('#borrow-search-form').addEventListener('submit', (e) => { e.preventDefault(); loadBorrows(); });
  $('#btn-open-fine-calc').addEventListener('click', () => {
    openModal('逾期滞纳金核算器', `
      <form id="fine-calc-form" class="stack-form">
        <div class="field"><label>逾期天数</label><input name="overdueDays" type="number" min="0" value="10" required /></div>
        <div class="field"><label>单日滞纳金费率（元/天，默认 0.10）</label><input name="dailyRate" type="number" step="0.05" value="0.10" required /></div>
        <button type="submit" class="btn btn-primary">立即核算</button>
        <div id="fine-calc-result" class="alert-item hidden"></div>
      </form>
    `, (body) => {
      body.querySelector('#fine-calc-form').onsubmit = async (ev) => {
        ev.preventDefault();
        try {
          const r = await api('/api/borrows/calc-fine', { method: 'POST', json: Object.fromEntries(new FormData(ev.target)) });
          const box = body.querySelector('#fine-calc-result');
          box.classList.remove('hidden');
          box.innerHTML = `逾期 <strong>${r.overdueDays}</strong> 天 × ¥${r.dailyRate}/天 = <strong style="color:#dc2626">¥${Number(r.fineAmount).toFixed(2)} 元</strong>`;
        } catch (err) { toast(err.message, 'err'); }
      };
    });
  });

  async function downloadFile(path, fallbackName) {
    try {
      const resp = await fetch(path, {
        headers: state.token ? { Authorization: `Bearer ${state.token}` } : {}
      });
      if (!resp.ok) {
        const err = await resp.json().catch(() => ({ message: `下载失败 (${resp.status})` }));
        throw new Error(err.message || `下载失败 (${resp.status})`);
      }
      const blob = await resp.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = fallbackName;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      toast(`已导出 ${fallbackName}`);
    } catch (err) {
      toast(err.message, 'err');
    }
  }
  $('#btn-export-borrows-xlsx').onclick = () => downloadFile('/api/reports/borrows?format=xlsx', '借阅记录清单.xlsx');
  $('#btn-export-borrows-csv').onclick = () => downloadFile('/api/reports/borrows?format=csv', '借阅记录清单.csv');
  $('#btn-export-stats-xlsx').onclick = () => downloadFile('/api/reports/stats?format=xlsx', '热门图书统计报表.xlsx');
  $('#btn-export-stats-csv').onclick = () => downloadFile('/api/reports/stats?format=csv', '热门图书统计报表.csv');

  // 报警点配置保存
  $('#settings-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    try {
      const updated = await api('/api/settings', { method: 'PUT', json: Object.fromEntries(new FormData(e.target)) });
      if (state.dashboard) state.dashboard.settings = updated;
      state.settings = {
        ...state.settings,
        ...updated,
        default_borrow_days: Number(updated.default_borrow_days || 30),
        max_renew_times: Number(updated.max_renew_times ?? 1)
      };
      toast('报警点与业务规则配置已更新');
      await loadAlerts();
    } catch (err) { toast(err.message, 'err'); }
  });

  // 立即备份（防双击）
  $('#btn-create-backup').addEventListener('click', async (e) => {
    await withLock(e.currentTarget, async () => {
      try {
        const info = await api('/api/admin/backups', { method: 'POST', json: { tag: 'manual' } });
        toast(`备份成功：${info.fileName}（${info.rowCount} 行）`);
        loadAdmin();
      } catch (err) { toast(err.message, 'err'); }
    });
  });

  // 校验哈希链完整性
  $('#btn-verify-logs').addEventListener('click', async (e) => {
    await withLock(e.currentTarget, async () => {
      try {
        const res = await api('/api/admin/logs/verify');
        const badge = $('#log-verify-badge');
        badge.className = `tag ${res.valid ? 'tag-green' : 'tag-red'}`;
        badge.textContent = res.valid ? `校验通过（${res.total}条完整）` : `断链：#${res.brokenId}`;
        toast(res.message, res.valid ? 'ok' : 'err');
      } catch (err) { toast(err.message, 'err'); }
    });
  });

  // 委托点击事件（续借、快捷归还、挂失/解冻、缴清、损毁丢失、恢复备份、权限修改、页面跳转）
  document.addEventListener('click', async (e) => {
    const btn = e.target.closest('button');
    if (!btn) return;
    try {
      if (btn.dataset.jump) return switchTab(btn.dataset.jump);

      if (btn.dataset.renewId) {
        return withLock(btn, async () => {
          const rec = await api(`/api/borrows/${btn.dataset.renewId}/renew`, { method: 'POST' });
          toast(`续借成功！新应还日期：${rec.dueDate}`);
          await switchTab(state.activeTab);
        });
      }

      if (btn.dataset.quickReturnBook) {
        return withLock(btn, async () => {
          const rec = await api('/api/borrows/return', {
            method: 'POST',
            json: { bookNo: btn.dataset.quickReturnBook, readerCardNo: btn.dataset.quickReturnCard, payImmediately: true }
          });
          toast(`归还成功！${rec.remark}`);
          await loadBorrows();
        });
      }

      if (btn.dataset.readerEdit) {
        const cardNo = btn.dataset.readerEdit;
        openModal(`编辑读者档案（${cardNo}）`, `
          <form id="edit-reader-form" class="stack-form">
            <div class="field"><label>读者姓名</label><input name="name" value="${esc(btn.dataset.name)}" required /></div>
            <div class="field"><label>联系电话</label><input name="phone" value="${esc(btn.dataset.phone)}" required /></div>
            <div class="field"><label>证件号码</label><input name="idNumber" value="${esc(btn.dataset.idno)}" /></div>
            <div class="field"><label>所属单位/班级</label><input name="department" value="${esc(btn.dataset.dept)}" /></div>
            <button type="submit" class="btn btn-primary">保存修改</button>
          </form>
        `, (body) => {
          body.querySelector('#edit-reader-form').onsubmit = async (ev) => {
            ev.preventDefault();
            try {
              await api(`/api/readers/${cardNo}`, { method: 'PUT', json: Object.fromEntries(new FormData(ev.target)) });
              toast('读者档案已更新');
              closeModal();
              loadReaders();
            } catch (err) { toast(err.message, 'err'); }
          };
        });
        return;
      }

      if (btn.dataset.readerToggle) {
        await api(`/api/readers/${btn.dataset.readerToggle}/status`, { method: 'POST', json: { status: btn.dataset.next } });
        toast(btn.dataset.next === 'FROZEN' ? '借书卡已挂失冻结' : '借书卡已补卡解冻');
        return loadReaders();
      }

      if (btn.dataset.readerPay) {
        await api(`/api/readers/${btn.dataset.readerPay}/pay-fine`, { method: 'POST' });
        toast('读者滞纳金已结清，可正常办理借书');
        return loadReaders();
      }

      if (btn.dataset.bookStatus) {
        const bookNo = btn.dataset.bookStatus;
        openModal(`变更图书状态（${bookNo}）`, `
          <form id="book-status-form" class="stack-form">
            <div class="field"><label>目标状态</label>
              <select name="status">
                <option value="DAMAGED">损毁报废 (DAMAGED)</option>
                <option value="LOST">读者遗失 (LOST)</option>
                <option value="AVAILABLE">恢复在馆 (AVAILABLE)</option>
              </select>
            </div>
            <div class="field"><label>台账备注 / 赔偿说明</label><textarea name="remark" rows="3" placeholder="例如：书页污损严重已报废 / 读者按原价赔偿" required></textarea></div>
            <button type="submit" class="btn btn-primary">提交变更</button>
          </form>
        `, (body) => {
          body.querySelector('#book-status-form').onsubmit = async (ev) => {
            ev.preventDefault();
            try {
              await api(`/api/books/${bookNo}/status`, { method: 'POST', json: Object.fromEntries(new FormData(ev.target)) });
              toast('图书台账状态已更新');
              closeModal();
              loadBooks();
            } catch (err) { toast(err.message, 'err'); }
          };
        });
        return;
      }

      if (btn.dataset.restoreFile) {
        if (!confirm(`确定要从备份 ${btn.dataset.restoreFile} 恢复数据库吗？当前数据将被覆盖。`)) return;
        const r = await api('/api/admin/backups/restore', { method: 'POST', json: { fileName: btn.dataset.restoreFile } });
        toast(`数据库恢复成功，共执行 ${r.executedStatements} 条 SQL`);
        return loadAdmin();
      }

      if (btn.dataset.editUser) {
        const uname = btn.dataset.editUser;
        openModal(`配置账号权限（${uname}）`, `
          <form id="perm-form" class="stack-form">
            <div class="field"><label>角色</label>
              <select name="role">
                <option value="ADMIN" ${btn.dataset.role === 'ADMIN' ? 'selected' : ''}>系统管理员 (ADMIN)</option>
                <option value="READER" ${btn.dataset.role === 'READER' ? 'selected' : ''}>普通读者 (READER)</option>
              </select>
            </div>
            <div class="field"><label>权限标识（逗号分隔）</label><input name="permissions" value="${esc(btn.dataset.perms)}" /></div>
            <div class="field"><label>账号状态</label>
              <select name="status">
                <option value="ACTIVE" ${btn.dataset.status === 'ACTIVE' ? 'selected' : ''}>正常 (ACTIVE)</option>
                <option value="DISABLED" ${btn.dataset.status === 'DISABLED' ? 'selected' : ''}>禁用 (DISABLED)</option>
              </select>
            </div>
            <button type="submit" class="btn btn-primary">保存权限配置</button>
          </form>
        `, (body) => {
          body.querySelector('#perm-form').onsubmit = async (ev) => {
            ev.preventDefault();
            try {
              await api(`/api/admin/users/${uname}`, { method: 'PUT', json: Object.fromEntries(new FormData(ev.target)) });
              toast('用户权限已更新');
              closeModal();
              loadAdmin();
            } catch (err) { toast(err.message, 'err'); }
          };
        });
      }
    } catch (err) {
      toast(err.message, 'err');
    }
  });

  initSession();
})();
