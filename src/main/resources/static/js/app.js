/* Expense Tracker - vanilla JS single page app.
 * No innerHTML is used anywhere: all API/user data is rendered via textContent. */
(function () {
  'use strict';

  const TOKEN_KEY = 'et_token';
  const USER_KEY = 'et_user';
  const PAGE_SIZE = 10;
  const VIEWS = ['dashboard', 'expenses', 'budgets'];
  const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });

  const state = {
    view: 'dashboard',
    month: monthValue(new Date()),
    categories: [],
    page: 0,
    rows: [],
    editingId: null,
  };
  const seq = { dashboard: 0, expenses: 0, budgets: 0 }; // ignore out-of-order responses

  const $ = (id) => document.getElementById(id);

  /* ---------- DOM + formatting helpers ---------- */

  function el(tag, props, ...children) {
    const node = document.createElement(tag);
    Object.entries(props || {}).forEach(([key, value]) => {
      if (key === 'class') node.className = value;
      else if (key === 'text') node.textContent = value;
      else node.setAttribute(key, value);
    });
    children.forEach((child) => {
      if (child === null || child === undefined) return;
      node.append(child instanceof Node ? child : document.createTextNode(String(child)));
    });
    return node;
  }

  function pad(n) { return String(n).padStart(2, '0'); }
  function dateValue(d) { return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; }
  function monthValue(d) { return `${d.getFullYear()}-${pad(d.getMonth() + 1)}`; }

  function parseMonth(value) {
    const m = /^(\d{4})-(0[1-9]|1[0-2])$/.exec(value || '');
    return m ? { year: Number(m[1]), month: Number(m[2]) } : null;
  }

  function monthRange({ year, month }) {
    const lastDay = new Date(year, month, 0).getDate();
    return { from: `${year}-${pad(month)}-01`, to: `${year}-${pad(month)}-${pad(lastDay)}` };
  }

  function monthLabel({ year, month }) {
    return new Date(year, month - 1, 1).toLocaleDateString('en-IN', { month: 'long', year: 'numeric' });
  }

  function displayDate(value) {
    const [y, m, d] = String(value).split('-').map(Number);
    if (!y || !m || !d) return String(value);
    return new Date(y, m - 1, d).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
  }

  /* ---------- Session ---------- */

  const getToken = () => sessionStorage.getItem(TOKEN_KEY);

  function saveSession(auth) {
    sessionStorage.setItem(TOKEN_KEY, auth.token);
    sessionStorage.setItem(USER_KEY, auth.username || '');
  }

  function clearSession() {
    sessionStorage.removeItem(TOKEN_KEY);
    sessionStorage.removeItem(USER_KEY);
  }

  /* ---------- API client ---------- */

  class ApiError extends Error {
    constructor(status, message, fieldErrors) {
      super(message);
      this.status = status;
      this.fieldErrors = fieldErrors || {};
      this.unauthorized = false;
    }
  }

  function buildUrl(path, params) {
    const qs = new URLSearchParams();
    Object.entries(params || {}).forEach(([key, value]) => {
      if (value !== '' && value !== null && value !== undefined) qs.append(key, value);
    });
    const query = qs.toString();
    return query ? `${path}?${query}` : path;
  }

  async function api(path, options) {
    const { method = 'GET', body, params } = options || {};
    const headers = { Accept: 'application/json' };
    const token = getToken();
    if (token) headers.Authorization = `Bearer ${token}`;
    if (body !== undefined) headers['Content-Type'] = 'application/json';

    let res;
    try {
      res = await fetch(buildUrl(path, params), {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
      });
    } catch (e) {
      throw new ApiError(0, 'Cannot reach the server. Check your connection and try again.');
    }
    if (res.status === 204) return null;

    const data = await res.json().catch(() => null);
    if (res.ok) return data;

    const err = new ApiError(res.status, (data && data.message) || `Request failed (${res.status}).`, data && data.fieldErrors);
    if (res.status === 401 && token) {
      err.unauthorized = true;
      logout('Your session has expired. Please sign in again.');
    }
    throw err;
  }

  /* ---------- Messages, errors, busy state ---------- */

  function clearFlash() {
    $('flash').replaceChildren();
  }

  function showFlash(message, kind) {
    const dismiss = el('button', { type: 'button', class: 'btn btn-secondary btn-small', text: 'Dismiss' });
    dismiss.addEventListener('click', clearFlash);
    const role = kind === 'success' ? 'status' : 'alert';
    $('flash').replaceChildren(el('div', { class: `alert alert-${kind}`, role }, el('span', { text: message }), dismiss));
  }

  function clearErrors(form) {
    form.querySelectorAll('[data-error-for]').forEach((slot) => { slot.textContent = ''; });
    form.querySelectorAll('[aria-invalid]').forEach((input) => input.removeAttribute('aria-invalid'));
    const box = form.querySelector('.form-error');
    box.textContent = '';
    box.hidden = true;
  }

  function showErrors(form, err) {
    if (err.unauthorized) return;
    const slots = Array.from(form.querySelectorAll('[data-error-for]'));
    const leftovers = [];
    Object.entries(err.fieldErrors).forEach(([field, message]) => {
      const slot = slots.find((s) => s.dataset.errorFor === field);
      if (!slot) { leftovers.push(`${field}: ${message}`); return; }
      slot.textContent = message;
      const input = form.elements.namedItem(field);
      if (input instanceof HTMLElement) input.setAttribute('aria-invalid', 'true');
    });
    const box = form.querySelector('.form-error');
    box.textContent = [err.message, ...leftovers].join(' ');
    box.hidden = false;
  }

  async function submitForm(form, action) {
    const button = form.querySelector('button[type="submit"]');
    clearErrors(form);
    button.disabled = true;
    try {
      await action();
    } catch (err) {
      showErrors(form, err instanceof ApiError ? err : new ApiError(0, 'Something went wrong.'));
    } finally {
      button.disabled = false;
    }
  }

  function renderLoading(box) {
    box.replaceChildren(el('p', { class: 'state', role: 'status', text: 'Loading...' }));
  }

  function renderError(box, err, retry) {
    if (err.unauthorized) return;
    const retryBtn = el('button', { type: 'button', class: 'btn btn-secondary', text: 'Try again' });
    retryBtn.addEventListener('click', retry);
    box.replaceChildren(el('div', { class: 'state state-error', role: 'alert' }, el('p', { text: err.message }), retryBtn));
  }

  function renderEmpty(box, message, ctaLabel, onCta) {
    const parts = [el('p', { text: message })];
    if (ctaLabel) {
      const cta = el('button', { type: 'button', class: 'btn btn-primary', text: ctaLabel });
      cta.addEventListener('click', onCta);
      parts.push(cta);
    }
    box.replaceChildren(el('div', { class: 'state' }, ...parts));
  }

  /* ---------- Shared table pieces ---------- */

  function table(caption, headers, rows) {
    const head = el('tr', null, ...headers.map((h) => el('th', { scope: 'col', class: h.num ? 'num' : '', text: h.label })));
    return el('div', { class: 'table-wrap' },
      el('table', null,
        el('caption', { class: 'visually-hidden', text: caption }),
        el('thead', null, head),
        el('tbody', null, ...rows)));
  }

  function budgetBar(spent, limit, exceeded, label) {
    const real = limit > 0 ? Math.round((spent / limit) * 100) : 0;
    const bar = el('progress', { class: exceeded ? 'bar over' : 'bar', max: '100', value: String(Math.min(real, 100)), 'aria-label': label });
    bar.textContent = `${real}%`;
    return el('div', { class: 'bar-cell' }, bar, el('span', { class: exceeded ? 'bar-pct over-text' : 'bar-pct', text: `${real}%` }));
  }

  function overBadge(exceeded) {
    return exceeded ? el('span', { class: 'over-text', text: ' Over budget' }) : null;
  }

  /* ---------- Auth screens ---------- */

  function showAuth(notice) {
    $('auth-section').hidden = false;
    $('main-nav').hidden = true;
    $('user-box').hidden = true;
    VIEWS.forEach((v) => { $(`view-${v}`).hidden = true; });
    showAuthPanel('login');
    setAuthNotice(notice);
  }

  function showAuthPanel(name) {
    $('login-panel').hidden = name !== 'login';
    $('register-panel').hidden = name !== 'register';
    $(name === 'login' ? 'login-username' : 'reg-username').focus({ preventScroll: true });
  }

  function setAuthNotice(message) {
    const box = $('auth-notice');
    box.textContent = message || '';
    box.hidden = !message;
  }

  async function handleLogin(event) {
    event.preventDefault();
    const form = event.currentTarget;
    await submitForm(form, async () => {
      const auth = await api('/api/auth/login', {
        method: 'POST',
        body: { username: form.username.value.trim(), password: form.password.value },
      });
      form.reset();
      saveSession(auth);
      await enterApp();
    });
  }

  async function handleRegister(event) {
    event.preventDefault();
    const form = event.currentTarget;
    await submitForm(form, async () => {
      const user = await api('/api/auth/register', {
        method: 'POST',
        body: { username: form.username.value.trim(), email: form.email.value.trim(), password: form.password.value },
      });
      form.reset();
      showAuthPanel('login');
      $('login-username').value = user.username;
      $('login-password').focus();
      setAuthNotice('Account created. Please sign in.');
    });
  }

  function logout(message) {
    clearSession();
    clearFlash();
    state.categories = [];
    state.rows = [];
    state.page = 0;
    resetExpenseForm();
    ['dashboard-content', 'expense-list', 'budget-list'].forEach((id) => $(id).replaceChildren());
    showAuth(message);
  }

  async function enterApp() {
    setAuthNotice('');
    $('auth-section').hidden = true;
    $('main-nav').hidden = false;
    $('user-box').hidden = false;
    $('user-name').textContent = sessionStorage.getItem(USER_KEY) || '';
    syncMonthInputs();
    setFilterDefaults();
    await showView('dashboard');
  }

  /* ---------- Navigation ---------- */

  async function showView(name, focusHeading) {
    state.view = name;
    VIEWS.forEach((v) => { $(`view-${v}`).hidden = v !== name; });
    document.querySelectorAll('.nav-btn').forEach((btn) => {
      if (btn.dataset.view === name) btn.setAttribute('aria-current', 'page');
      else btn.removeAttribute('aria-current');
    });
    clearFlash();
    if (focusHeading) $(`heading-${name}`).focus();
    if (name !== 'dashboard') await ensureCategories();
    loadCurrentView();
  }

  function loadCurrentView() {
    if (state.view === 'dashboard') loadDashboard();
    else if (state.view === 'expenses') loadExpenses();
    else loadBudgets();
  }

  function syncMonthInputs() {
    $('dash-month').value = state.month;
    $('budget-month').value = state.month;
    const parsed = parseMonth(state.month);
    $('budget-month-label').textContent = parsed ? monthLabel(parsed) : '';
  }

  function handleMonthChange(event) {
    if (!parseMonth(event.target.value)) return; // ignore incomplete / invalid input
    state.month = event.target.value;
    state.page = 0;
    syncMonthInputs();
    setFilterDefaults();
    loadCurrentView();
  }

  /* ---------- Categories ---------- */

  async function ensureCategories() {
    if (state.categories.length) return;
    try {
      state.categories = await api('/api/categories');
      fillCategorySelect($('exp-category'), 'Select a category');
      fillCategorySelect($('bud-category'), 'Select a category');
      fillCategorySelect($('filter-category'), 'All categories');
    } catch (err) {
      if (!err.unauthorized) showFlash(`Could not load categories: ${err.message}`, 'error');
    }
  }

  function fillCategorySelect(select, placeholder) {
    const previous = select.value;
    const options = state.categories.map((c) => el('option', { value: String(c.id), text: c.name }));
    select.replaceChildren(el('option', { value: '', text: placeholder }), ...options);
    select.value = previous;
  }

  /* ---------- Dashboard ---------- */

  async function loadDashboard() {
    const box = $('dashboard-content');
    const period = parseMonth(state.month);
    const mine = ++seq.dashboard;
    renderLoading(box);
    try {
      const report = await api('/api/reports/monthly', { params: period });
      if (mine === seq.dashboard) renderDashboard(box, report);
    } catch (err) {
      if (mine === seq.dashboard) renderError(box, err, loadDashboard);
    }
  }

  function stat(label, value) {
    return el('div', { class: 'stat' }, el('p', { class: 'stat-label', text: label }), el('p', { class: 'stat-value', text: value }));
  }

  function renderDashboard(box, report) {
    const summary = el('div', { class: 'card summary' },
      stat(`Total spent in ${monthLabel(report)}`, money.format(report.total)),
      stat('Expenses', String(report.expenseCount)));
    if (!report.byCategory.length) {
      const empty = el('div', { class: 'card' });
      renderEmpty(empty, 'No expenses recorded for this month.', 'Add an expense', () => showView('expenses', true));
      box.replaceChildren(summary, empty);
      return;
    }
    const rows = report.byCategory.map(categoryRow);
    const headers = [{ label: 'Category' }, { label: 'Spent', num: true }, { label: 'Budget', num: true },
      { label: 'Remaining', num: true }, { label: 'Progress' }];
    box.replaceChildren(summary, el('div', { class: 'card' }, table('Spending by category', headers, rows)));
  }

  function categoryRow(c) {
    const hasBudget = c.budget !== null && c.budget !== undefined;
    const progress = hasBudget ? budgetBar(c.total, c.budget, c.exceeded, `${c.categoryName} budget used`) : '-';
    return el('tr', { class: c.exceeded ? 'exceeded' : '' },
      el('td', null, c.categoryName, overBadge(c.exceeded)),
      el('td', { class: 'num', text: money.format(c.total) }),
      el('td', { class: 'num', text: hasBudget ? money.format(c.budget) : '-' }),
      el('td', { class: 'num', text: hasBudget ? money.format(c.remaining) : '-' }),
      el('td', null, progress));
  }

  /* ---------- Expenses: list, filters, pagination ---------- */

  function setFilterDefaults() {
    const range = monthRange(parseMonth(state.month));
    $('filter-from').value = range.from;
    $('filter-to').value = range.to;
    $('filter-category').value = '';
  }

  async function loadExpenses() {
    const box = $('expense-list');
    const mine = ++seq.expenses;
    renderLoading(box);
    $('pagination').hidden = true;
    try {
      const page = await api('/api/expenses', {
        params: {
          from: $('filter-from').value,
          to: $('filter-to').value,
          categoryId: $('filter-category').value,
          page: state.page,
          size: PAGE_SIZE,
        },
      });
      if (mine === seq.expenses) renderExpenses(box, page);
    } catch (err) {
      if (mine === seq.expenses) renderError(box, err, loadExpenses);
    }
  }

  function renderExpenses(box, page) {
    state.rows = page.content;
    if (!page.content.length) {
      renderEmpty(box, 'No expenses match these filters.', 'Add an expense', () => $('exp-amount').focus());
      return;
    }
    const headers = [{ label: 'Date' }, { label: 'Category' }, { label: 'Description' },
      { label: 'Amount', num: true }, { label: 'Actions', num: true }];
    box.replaceChildren(el('div', { class: 'card' }, table('Expenses', headers, page.content.map(expenseRow))));
    renderPagination(page);
  }

  function expenseRow(exp) {
    const what = `${exp.description || exp.categoryName} on ${displayDate(exp.expenseDate)}`;
    const edit = el('button', { type: 'button', class: 'btn btn-secondary btn-small', text: 'Edit', 'aria-label': `Edit ${what}` });
    const del = el('button', { type: 'button', class: 'btn btn-danger btn-small', text: 'Delete', 'aria-label': `Delete ${what}` });
    edit.addEventListener('click', () => startEdit(exp));
    del.addEventListener('click', () => deleteExpense(exp, what));
    return el('tr', null,
      el('td', { text: displayDate(exp.expenseDate) }),
      el('td', { text: exp.categoryName }),
      el('td', { text: exp.description || '-' }),
      el('td', { class: 'num', text: money.format(exp.amount) }),
      el('td', null, el('div', { class: 'row-actions' }, edit, del)));
  }

  function renderPagination(page) {
    const pages = Math.max(page.totalPages, 1);
    $('page-info').textContent = `Page ${page.page + 1} of ${pages} (${page.totalElements} expenses)`;
    $('page-prev').disabled = page.page <= 0;
    $('page-next').disabled = page.page + 1 >= pages;
    $('pagination').hidden = false;
  }

  function changePage(delta) {
    state.page = Math.max(0, state.page + delta);
    loadExpenses();
  }

  function applyFilters(event) {
    event.preventDefault();
    state.page = 0;
    loadExpenses();
  }

  function resetFilters() {
    setFilterDefaults();
    state.page = 0;
    loadExpenses();
  }

  /* ---------- Expenses: add / edit / delete ---------- */

  const numberOrNull = (value) => (value === '' ? null : Number(value));

  function expenseBody(form) {
    return {
      amount: numberOrNull(form.amount.value),
      categoryId: numberOrNull(form.categoryId.value),
      description: form.description.value.trim() || null,
      expenseDate: form.expenseDate.value || null,
    };
  }

  async function handleExpenseSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    await submitForm(form, async () => {
      const editing = state.editingId !== null;
      const saved = await api(editing ? `/api/expenses/${state.editingId}` : '/api/expenses', {
        method: editing ? 'PUT' : 'POST',
        body: expenseBody(form),
      });
      if (saved && saved.budgetWarning) showFlash(saved.budgetWarning, 'warning');
      else showFlash(editing ? 'Expense updated.' : 'Expense added.', 'success');
      resetExpenseForm();
      loadExpenses();
    });
  }

  function resetExpenseForm() {
    const form = $('expense-form');
    state.editingId = null;
    form.reset();
    clearErrors(form);
    $('exp-date').value = dateValue(new Date());
    $('exp-date').max = dateValue(new Date());
    $('expense-form-title').textContent = 'Add expense';
    $('expense-submit').textContent = 'Add expense';
    $('expense-cancel').hidden = true;
  }

  function startEdit(exp) {
    const form = $('expense-form');
    clearErrors(form);
    state.editingId = exp.id;
    form.amount.value = exp.amount;
    form.categoryId.value = String(exp.categoryId);
    form.expenseDate.value = exp.expenseDate;
    form.description.value = exp.description || '';
    $('expense-form-title').textContent = 'Edit expense';
    $('expense-submit').textContent = 'Save changes';
    $('expense-cancel').hidden = false;
    form.scrollIntoView({ block: 'center' });
    form.amount.focus({ preventScroll: true });
  }

  async function deleteExpense(exp, what) {
    if (!window.confirm(`Delete ${what} (${money.format(exp.amount)})?`)) return;
    try {
      await api(`/api/expenses/${exp.id}`, { method: 'DELETE' });
      if (state.editingId === exp.id) resetExpenseForm();
      if (state.rows.length === 1 && state.page > 0) state.page -= 1;
      showFlash('Expense deleted.', 'success');
      loadExpenses();
    } catch (err) {
      if (!err.unauthorized) showFlash(err.message, 'error');
    }
  }

  /* ---------- Budgets ---------- */

  async function loadBudgets() {
    const box = $('budget-list');
    const mine = ++seq.budgets;
    renderLoading(box);
    try {
      const budgets = await api('/api/budgets', { params: parseMonth(state.month) });
      if (mine === seq.budgets) renderBudgets(box, budgets);
    } catch (err) {
      if (mine === seq.budgets) renderError(box, err, loadBudgets);
    }
  }

  function renderBudgets(box, budgets) {
    if (!budgets.length) {
      renderEmpty(box, 'No budgets set for this month yet. Use the form above to add one.');
      return;
    }
    const headers = [{ label: 'Category' }, { label: 'Limit', num: true }, { label: 'Spent', num: true },
      { label: 'Remaining', num: true }, { label: 'Progress' }, { label: 'Actions', num: true }];
    box.replaceChildren(el('div', { class: 'card' }, table('Budgets for the selected month', headers, budgets.map(budgetRow))));
  }

  function budgetRow(b) {
    const del = el('button', { type: 'button', class: 'btn btn-danger btn-small', text: 'Delete', 'aria-label': `Delete ${b.categoryName} budget` });
    del.addEventListener('click', () => deleteBudget(b));
    return el('tr', { class: b.exceeded ? 'exceeded' : '' },
      el('td', null, b.categoryName, overBadge(b.exceeded)),
      el('td', { class: 'num', text: money.format(b.limitAmount) }),
      el('td', { class: 'num', text: money.format(b.spent) }),
      el('td', { class: 'num', text: money.format(b.remaining) }),
      el('td', null, budgetBar(b.spent, b.limitAmount, b.exceeded, `${b.categoryName} budget used`)),
      el('td', null, el('div', { class: 'row-actions' }, del)));
  }

  async function handleBudgetSubmit(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const period = parseMonth(state.month);
    await submitForm(form, async () => {
      if (!period) throw new ApiError(0, 'Pick a valid month first.');
      await api('/api/budgets', {
        method: 'POST',
        body: { categoryId: numberOrNull(form.categoryId.value), year: period.year, month: period.month,
          limitAmount: numberOrNull(form.limitAmount.value) },
      });
      form.reset();
      showFlash('Budget saved.', 'success');
      loadBudgets();
    });
  }

  async function deleteBudget(b) {
    if (!window.confirm(`Delete the ${b.categoryName} budget?`)) return;
    try {
      await api(`/api/budgets/${b.id}`, { method: 'DELETE' });
      showFlash('Budget deleted.', 'success');
      loadBudgets();
    } catch (err) {
      if (!err.unauthorized) showFlash(err.message, 'error');
    }
  }

  /* ---------- Init ---------- */

  function bindEvents() {
    $('login-form').addEventListener('submit', handleLogin);
    $('register-form').addEventListener('submit', handleRegister);
    $('show-register').addEventListener('click', () => { setAuthNotice(''); showAuthPanel('register'); });
    $('show-login').addEventListener('click', () => showAuthPanel('login'));
    $('logout-btn').addEventListener('click', () => logout('You have been signed out.'));
    document.querySelectorAll('.nav-btn').forEach((btn) => {
      btn.addEventListener('click', () => showView(btn.dataset.view, true));
    });
    $('dash-month').addEventListener('change', handleMonthChange);
    $('budget-month').addEventListener('change', handleMonthChange);
    $('expense-form').addEventListener('submit', handleExpenseSubmit);
    $('expense-cancel').addEventListener('click', resetExpenseForm);
    $('filter-form').addEventListener('submit', applyFilters);
    $('filter-reset').addEventListener('click', resetFilters);
    $('page-prev').addEventListener('click', () => changePage(-1));
    $('page-next').addEventListener('click', () => changePage(1));
    $('budget-form').addEventListener('submit', handleBudgetSubmit);
  }

  function init() {
    bindEvents();
    resetExpenseForm();
    if (getToken()) enterApp();
    else showAuth();
  }

  init();
})();
