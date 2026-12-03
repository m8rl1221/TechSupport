const SESSION_KEY = 'ts_session';
let session = null;
let pageRole = null;
let catalogs = { categories: [], priorities: [], statuses: [], workload: [] };
let currentTicket = null;

const $ = id => document.getElementById(id);

function esc(str) {
    return String(str ?? '')
        .replace(/&/g, '&amp;').replace(/</g, '&lt;')
        .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

function fmtDate(dt) { return dt ? dt.replace('T', ' ').slice(0, 16) : '—'; }

function showAlert(elId, msg, isErr = true) {
    const el = $(elId);
    if (!el) return;
    el.textContent = msg;
    el.className = 'alert ' + (isErr ? 'err' : 'ok');
    el.classList.remove('hidden');
}

function hideAlert(elId) { const el = $(elId); if (el) el.classList.add('hidden'); }

function pageForRole(role) {
    if (role === 'CUSTOMER') return '/cliente.html';
    if (role === 'COORDINATOR') return '/coordinador.html';
    return '/tecnico.html';
}

async function api(path, options = {}) {
    const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
    if (session?.token) headers['X-Auth-Token'] = session.token;
    const res = await fetch('/api' + path, { ...options, headers });
    const text = await res.text();
    let data = null;
    try { data = text ? JSON.parse(text) : null; } catch { data = { error: text }; }
    if (res.status === 401 && !path.startsWith('/auth/')) {
        sessionStorage.removeItem(SESSION_KEY);
        location.href = '/index.html';
        throw new Error('Sesión expirada');
    }
    if (!res.ok) throw new Error(data?.error || data?.message || ('Error HTTP ' + res.status));
    return data;
}

// --- LOGIN ---
function initLogin() {
    const saved = sessionStorage.getItem(SESSION_KEY);
    if (saved) {
        try {
            const s = JSON.parse(saved);
            if (s?.token && s?.role) { location.href = pageForRole(s.role); return; }
        } catch {}
    }
    $('loginForm').addEventListener('submit', async e => {
        e.preventDefault();
        hideAlert('loginError');
        try {
            const res = await api('/auth/login', {
                method: 'POST',
                body: JSON.stringify({
                    username: $('loginUser').value.trim(),
                    password: $('loginPass').value
                })
            });
            sessionStorage.setItem(SESSION_KEY, JSON.stringify(res));
            location.href = pageForRole(res.role);
        } catch (err) {
            showAlert('loginError', err.message, true);
        }
    });
}

// --- INICIO DE CADA PÁGINA POR ROL ---
function initDashboard(expectedRole) {
    pageRole = expectedRole;
    const raw = sessionStorage.getItem(SESSION_KEY);
    if (!raw) { location.href = '/index.html'; return; }
    try { session = JSON.parse(raw); } catch { location.href = '/index.html'; return; }
    if (!session?.token || !session?.role) { location.href = '/index.html'; return; }
    if (session.role !== expectedRole) {
        location.href = pageForRole(session.role);
        return;
    }

    $('userName').textContent = `${session.fullName} (${session.username})`;
    $('userRole').textContent = session.role;

    if ($('createTicketForm')) {
        $('createTicketForm').addEventListener('submit', onCreateTicket);
    }
    if ($('commentForm')) {
        $('commentForm').addEventListener('submit', onAddComment);
    }

    loadDashboard();
}

async function logout() {
    try { await api('/auth/logout', { method: 'POST' }); } catch {}
    sessionStorage.removeItem(SESSION_KEY);
    location.href = '/index.html';
}

async function loadDashboard() {
    hideAlert('globalAlert');
    try {
        catalogs = await api('/catalogs');
        renderCatalogs();
        await loadTickets();
    } catch (err) {
        showAlert('globalAlert', err.message, true);
    }
}

function renderCatalogs() {
    if ($('newCat')) {
        $('newCat').innerHTML = catalogs.categories
            .map(c => `<option value="${c.catId}">${esc(c.catName)}</option>`).join('');
    }
    if ($('newPri')) {
        $('newPri').innerHTML = catalogs.priorities
            .map(p => `<option value="${p.priId}">${esc(p.priName)} (${p.responseHours}h)</option>`).join('');
    }
    if ($('fStatus')) {
        const cur = $('fStatus').value;
        $('fStatus').innerHTML = '<option value="">Todos</option>' +
            catalogs.statuses.map(s => `<option value="${s.staId}">${esc(s.staName)}</option>`).join('');
        $('fStatus').value = cur;
    }
    if ($('fPriority')) {
        const cur = $('fPriority').value;
        $('fPriority').innerHTML = '<option value="">Todas</option>' +
            catalogs.priorities.map(p => `<option value="${p.priId}">${esc(p.priName)}</option>`).join('');
        $('fPriority').value = cur;
    }
    if ($('fTech')) {
        const cur = $('fTech').value;
        $('fTech').innerHTML = '<option value="">Todos</option>' +
            catalogs.workload.map(w => `<option value="${w.empId}">${esc(w.employee)}</option>`).join('');
        $('fTech').value = cur;
    }
    if ($('workloadGrid')) {
        $('workloadGrid').innerHTML = catalogs.workload.map(w => `
      <div class="wl-card">
        <div>
          <div style="font-weight:700;">${esc(w.employee)}</div>
          <div class="meta">${esc(w.empRole)}</div>
        </div>
        <div class="wl-count">${w.activeTickets}</div>
      </div>
    `).join('');
    }
    if ($('myActiveCount')) {
        const mine = catalogs.workload.find(w => w.empId === session.id);
        $('myActiveCount').textContent = mine ? mine.activeTickets : 0;
    }
}

async function loadTickets() {
    const q = new URLSearchParams();
    if ($('fStatus')?.value) q.set('staId', $('fStatus').value);
    if ($('fPriority')?.value) q.set('priId', $('fPriority').value);
    if ($('fTech')?.value) q.set('empId', $('fTech').value);
    if ($('fSearch')?.value.trim()) q.set('search', $('fSearch').value.trim());
    q.set('sortBy', $('fSortBy').value);
    q.set('sortDir', $('fSortDir').value);

    const list = await api('/tickets?' + q.toString());
    $('ticketCount').textContent = `${list.length} ticket(s)`;

    const cols = pageRole === 'COORDINATOR' ? 9 : 8;
    $('ticketsBody').innerHTML = list.length ? list.map(t => {
        if (pageRole === 'CUSTOMER') {
            return `<tr>
        <td><strong>#${t.ticId}</strong></td>
        <td>${esc(t.title)}</td>
        <td>${esc(t.category)}</td>
        <td><span class="badge pri-${t.priId}">${esc(t.priority)}</span></td>
        <td><span class="badge sta-${t.staId}">${esc(t.status)}</span></td>
        <td>${esc(t.technician || 'Pendiente de asignación')}</td>
        <td>${t.hoursElapsed ?? 0}h</td>
        <td><button class="small secondary" onclick="openDetail(${t.ticId})">Ver</button></td>
      </tr>`;
        }
        if (pageRole === 'TECHNICIAN') {
            return `<tr>
        <td><strong>#${t.ticId}</strong></td>
        <td>${esc(t.title)}</td>
        <td>${esc(t.category)}</td>
        <td><span class="badge pri-${t.priId}">${esc(t.priority)}</span></td>
        <td><span class="badge sta-${t.staId}">${esc(t.status)}</span></td>
        <td>${esc(t.customer)}</td>
        <td>${t.hoursElapsed ?? 0}h</td>
        <td><button class="small secondary" onclick="openDetail(${t.ticId})">Gestionar</button></td>
      </tr>`;
        }
        return `<tr>
      <td><strong>#${t.ticId}</strong></td>
      <td>${esc(t.title)}</td>
      <td>${esc(t.category)}</td>
      <td><span class="badge pri-${t.priId}">${esc(t.priority)}</span></td>
      <td><span class="badge sta-${t.staId}">${esc(t.status)}</span></td>
      <td>${esc(t.customer)}</td>
      <td>${esc(t.technician || 'Sin asignar')}</td>
      <td>${t.hoursElapsed ?? 0}h</td>
      <td><button class="small secondary" onclick="openDetail(${t.ticId})">Ver</button></td>
    </tr>`;
    }).join('') : `<tr><td colspan="${cols}" class="meta" style="text-align:center;padding:20px;">No hay tickets para mostrar.</td></tr>`;
}

function clearFilters() {
    if ($('fSearch')) $('fSearch').value = '';
    if ($('fStatus')) $('fStatus').value = '';
    if ($('fPriority')) $('fPriority').value = '';
    if ($('fTech')) $('fTech').value = '';
    $('fSortBy').value = 'priority';
    $('fSortDir').value = 'ASC';
    loadTickets();
}

async function onCreateTicket(e) {
    e.preventDefault();
    hideAlert('globalAlert');
    try {
        const created = await api('/tickets', {
            method: 'POST',
            body: JSON.stringify({
                title: $('newTitle').value.trim(),
                description: $('newDesc').value.trim(),
                catId: Number($('newCat').value),
                priId: Number($('newPri').value)
            })
        });
        $('newTitle').value = '';
        $('newDesc').value = '';
        showAlert('globalAlert', `Ticket #${created.ticId} creado correctamente.`, false);
        await loadTickets();
    } catch (err) {
        showAlert('globalAlert', err.message, true);
    }
}

// --- DETALLE ---
async function openDetail(id) {
    hideAlert('detailAlert');
    try {
        const [t, comments, history] = await Promise.all([
            api(`/tickets/${id}`),
            api(`/tickets/${id}/comments`),
            api(`/tickets/${id}/history`)
        ]);
        currentTicket = t;
        renderDetail(t, comments, history);
        $('detailModal').classList.remove('hidden');
    } catch (err) {
        showAlert('globalAlert', err.message, true);
    }
}

function renderDetail(t, comments, history) {
    $('dTitle').textContent = `Ticket #${t.ticId} — ${t.title}`;
    $('dPriority').className = `badge pri-${t.priId}`;
    $('dPriority').textContent = t.priority;
    $('dStatus').className = `badge sta-${t.staId}`;
    $('dStatus').textContent = t.status;
    $('dCategory').textContent = t.category;
    $('dDesc').textContent = t.description;
    $('dMeta').innerHTML = `
    Cliente: <strong>${esc(t.customer)}</strong> (${esc(t.customerEmail)}) ·
    Técnico: <strong>${esc(t.technician || 'Sin asignar')}</strong> ·
    Creado: ${fmtDate(t.createdAt)} ·
    Resuelto: ${fmtDate(t.resolvedAt)} ·
    Cerrado: ${fmtDate(t.closedAt)}
  `;

    if (t.solution) {
        $('dSolution').textContent = t.solution;
        $('dSolutionWrap').classList.remove('hidden');
    } else {
        $('dSolutionWrap').classList.add('hidden');
    }

    const closed = t.staId === 6;
    if ($('staffActions')) {
        $('staffActions').classList.toggle('hidden', closed);
        if (!closed) {
            if ($('assignSelect')) {
                $('assignSelect').innerHTML = catalogs.workload
                    .map(w => `<option value="${w.empId}" ${w.empId === t.empId ? 'selected' : ''}>${esc(w.employee)} (${w.activeTickets})</option>`).join('');
            }
            $('statusSelect').innerHTML = catalogs.statuses
                .filter(s => s.staId >= 2 && s.staId <= 6)
                .map(s => `<option value="${s.staId}" ${s.staId === t.staId ? 'selected' : ''}>${esc(s.staName)}</option>`).join('');
            $('solutionInput').value = t.solution || '';
            $('statusDetailInput').value = '';
            toggleSolutionBox();
        }
    }

    $('commentForm').classList.toggle('hidden', closed);
    $('commentText').value = '';
    if ($('commentInternal')) $('commentInternal').checked = false;

    $('commentsList').innerHTML = comments.length ? comments.map(c => `
    <div class="comment-item ${c.internal ? 'internal' : ''}">
      <div class="row between">
        <strong>${esc(c.authorName)} <span class="badge">${esc(c.authorType)}</span> ${c.internal ? '<span class="badge" style="background:#facc15;color:#713f12;">INTERNA</span>' : ''}</strong>
        <span class="meta">${fmtDate(c.date)}</span>
      </div>
      <div style="margin-top:6px;">${esc(c.text)}</div>
    </div>
  `).join('') : '<div class="meta">Sin comentarios todavía.</div>';

    $('historyList').innerHTML = history.length ? history.map(h => `
    <div class="history-item">
      <div><strong>${esc(h.previousStatus || 'INICIO')} → ${esc(h.newStatus)}</strong> · <span class="meta">${fmtDate(h.date)}</span></div>
      <div>${esc(h.detail || '')} <span class="meta">— ${esc(h.authorName)}</span></div>
    </div>
  `).join('') : '<div class="meta">Sin movimientos registrados.</div>';
}

function toggleSolutionBox() {
    if ($('solutionInputWrap')) {
        $('solutionInputWrap').classList.toggle('hidden', Number($('statusSelect').value) !== 5);
    }
}

async function assignTicket(selfAssign) {
    hideAlert('detailAlert');
    try {
        const body = selfAssign ? {} : { empId: Number($('assignSelect').value) };
        await api(`/tickets/${currentTicket.ticId}/assign`, { method: 'PATCH', body: JSON.stringify(body) });
        await loadDashboard();
        await openDetail(currentTicket.ticId);
        showAlert('detailAlert', 'Ticket asignado correctamente.', false);
    } catch (err) {
        showAlert('detailAlert', err.message, true);
    }
}

async function updateStatus() {
    hideAlert('detailAlert');
    try {
        const newStatusId = Number($('statusSelect').value);
        await api(`/tickets/${currentTicket.ticId}/status`, {
            method: 'PATCH',
            body: JSON.stringify({
                newStatusId,
                solution: newStatusId === 5 ? $('solutionInput').value.trim() : null,
                detail: $('statusDetailInput').value.trim() || null
            })
        });
        await loadDashboard();
        await openDetail(currentTicket.ticId);
        showAlert('detailAlert', 'Estado actualizado.', false);
    } catch (err) {
        showAlert('detailAlert', err.message, true);
    }
}

async function onAddComment(e) {
    e.preventDefault();
    hideAlert('detailAlert');
    try {
        await api(`/tickets/${currentTicket.ticId}/comments`, {
            method: 'POST',
            body: JSON.stringify({
                text: $('commentText').value.trim(),
                internal: $('commentInternal') ? $('commentInternal').checked : false
            })
        });
        await openDetail(currentTicket.ticId);
    } catch (err) {
        showAlert('detailAlert', err.message, true);
    }
}

function closeDetail() { $('detailModal').classList.add('hidden'); currentTicket = null; }

// --- NOTIFICACIONES (SOLO COORDINADOR) ---
async function openNotifications() {
    hideAlert('notifAlert');
    try {
        const list = await api('/notifications');
        $('notifBody').innerHTML = list.length ? list.map(n => `
      <tr>
        <td>#${n.notId}</td>
        <td>#${n.ticId}</td>
        <td><span class="badge">${esc(n.type)}</span></td>
        <td>${esc(n.recipient)}</td>
        <td>${esc(n.subject)}</td>
        <td><span class="badge">${esc(n.status)}</span></td>
        <td>${n.attempts}</td>
      </tr>
    `).join('') : '<tr><td colspan="7" class="meta" style="text-align:center;">Sin notificaciones.</td></tr>';
        $('notifModal').classList.remove('hidden');
    } catch (err) {
        showAlert('globalAlert', err.message, true);
    }
}

async function processNotifications() {
    hideAlert('notifAlert');
    try {
        const res = await api('/notifications/process', { method: 'POST' });
        await openNotifications();
        showAlert('notifAlert', `Notificaciones procesadas: ${res.processed}`, false);
    } catch (err) {
        showAlert('notifAlert', err.message, true);
    }
}

function closeNotifications() { $('notifModal').classList.add('hidden'); }