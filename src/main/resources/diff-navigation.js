const workspace = document.querySelector('.workspace');
const comparison = document.querySelector('.comparison');
const main = document.querySelector('main');
const view = document.querySelector('#view');
const sync = document.querySelector('#sync');
const previous = document.querySelector('#previous');
const next = document.querySelector('#next');
const position = document.querySelector('#position');
const sidebar = document.querySelector('.changes');
const files = Array.from(sidebar.querySelectorAll('.file-group'));
const title = document.querySelector('.active-file');
let activeFile;
let links, rows, changes, entries, changeRows, tablePairs, tableRows;
const panes = ['Base revision', 'Current version'].map(label => {
    const pane = document.createElement('div');
    pane.className = 'comparison-pane';
    pane.setAttribute('role', 'region');
    pane.setAttribute('aria-label', label);
    pane.tabIndex = 0;
    return pane;
});
let selected = -1;
let independent = false;
let activePane = panes[1];
for (const pane of panes) pane.addEventListener('scroll', () => { activePane = pane; });

function scrollToTarget(target, block) {
    if (!target?.getClientRects().length) return;
    const scrollport = target.closest('.comparison-pane') ?? main;
    const mark = target.offsetHeight > scrollport.clientHeight ? target.querySelector('mark') : null;
    (mark ?? target).scrollIntoView({ block, inline: 'nearest' });
}

function revealSelection() {
    if (selected < 0) return;
    const id = links[selected].hash.slice(1);
    const targets = changes.get(id);
    const row = changeRows.get(id);
    if (independent) {
        panes.forEach((pane, side) => {
            scrollToTarget(targets.find(target => pane.contains(target)) ?? entries.get(row).slots[side], 'center');
        });
    } else {
        const target = targets.find(item => !item.matches('.gap, .table-gap') && item.getClientRects().length);
        scrollToTarget(target ?? row, 'center');
    }
}

function select(index) {
    if (index < 0 || index >= links.length) return;
    const old = links[selected];
    old?.removeAttribute('aria-current');
    changes.get(old?.hash.slice(1))?.forEach(target => target.classList.remove('current-change'));
    selected = index;
    const link = links[selected];
    changes.get(link.hash.slice(1)).forEach(target => target.classList.add('current-change'));
    link.closest('details').open = true;
    link.setAttribute('aria-current', 'location');
    link.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    position.textContent = `${selected + 1} / ${links.length}`;
    updateControls();
    revealSelection();
}

function adjacentFile(direction) {
    for (let i = files.indexOf(activeFile) + direction; i >= 0 && i < files.length; i += direction) {
        if (files[i].querySelector('a')) return files[i];
    }
}

function updateControls() {
    previous.disabled = selected <= 0 && !adjacentFile(-1);
    next.disabled = selected >= links.length - 1 && !adjacentFile(1);
}

function move(direction) {
    const index = selected + direction;
    if (index >= 0 && index < links.length) {
        select(index);
        return;
    }
    const file = adjacentFile(direction);
    if (!file) return;
    openFile(file);
    select(direction > 0 ? 0 : links.length - 1);
}

sidebar.addEventListener('click', event => {
    const link = event.target.closest('a');
    const group = event.target.closest('.file-group');
    if (link) {
        event.preventDefault();
        if (group && group !== activeFile) openFile(group);
        select(links.indexOf(link));
    } else if (group && group !== activeFile && event.target.closest('summary')) {
        event.preventDefault();
        openFile(group);
    }
});
previous.addEventListener('click', () => move(-1));
next.addEventListener('click', () => move(1));
document.addEventListener('keydown', event => {
    if ((!event.metaKey && !event.altKey) || event.ctrlKey || event.shiftKey) return;
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
    event.preventDefault();
    move(event.key === 'ArrowUp' ? -1 : 1);
});

function loadComparison() {
    links = Array.from((activeFile ?? sidebar).querySelectorAll('a'));
    rows = Array.from(main.querySelectorAll(':scope > .row'));
    changes = new Map(links.map(link => [link.hash.slice(1), []]));
    for (const target of main.querySelectorAll('[data-change]')) changes.get(target.dataset.change).push(target);
    entries = new Map(rows.map(row => [row, {
        cells: Array.from(row.children),
        slots: panes.map(() => {
            const slot = row.cloneNode(false);
            slot.removeAttribute('id');
            return slot;
        })
    }]));
    changeRows = new Map(Array.from(changes, ([id, targets]) => [id, targets[0].closest('.row')]));
    tablePairs = rows.flatMap(row => {
        const tables = Array.from(row.querySelectorAll(':scope > .cell > .paired-table'));
        if (tables.length !== 2) return [];
        const pairs = Array.from(tables[0].rows, (left, i) => [left, tables[1].rows[i], left.parentElement]);
        return [{ base: tables[0].closest('.cell'), pairs }];
    });
    tableRows = tablePairs.flatMap(table => table.pairs);
    position.textContent = `${links.length} ${links.length === 1 ? 'change' : 'changes'}`;
    updateControls();
    updateView();
}

function openFile(file) {
    links?.[selected]?.removeAttribute('aria-current');
    activeFile?.querySelector('summary').removeAttribute('aria-current');
    activeFile = file;
    selected = -1;
    independent = false;
    file.open = true;
    file.querySelector('summary').setAttribute('aria-current', 'true');
    title.textContent = file.dataset.path;
    main.replaceChildren(document.getElementById(file.dataset.file).content.cloneNode(true));
    main.scrollTop = 0;
    panes.forEach(pane => pane.replaceChildren());
    comparison.classList.remove('independent');
    loadComparison();
}

function mergeTables(unified) {
    for (const { base, pairs } of tablePairs) {
        const [oldHeader, newHeader] = pairs[0];
        if (oldHeader.cells.length !== newHeader.cells.length) continue;
        if (unified) {
            for (const [left, right] of pairs) {
                if (left.dataset.change && !left.matches('.table-gap')) {
                    left.classList.add('base-table-row');
                    right.before(left);
                }
            }
        } else if (base.classList.contains('merged')) {
            for (const [left, , parent] of pairs) parent.append(left);
        }
        base.classList.toggle('merged', unified);
    }
}

let tableFrame;
let afterAlignment;
function alignTables(after) {
    if (after) afterAlignment = after;
    cancelAnimationFrame(tableFrame);
    tableFrame = requestAnimationFrame(() => {
        for (const [left, right] of tableRows) left.style.height = right.style.height = '';
        if (view.value !== 'unified') {
            const heights = tableRows.map(([left, right]) =>
                Math.max(left.getBoundingClientRect().height, right.getBoundingClientRect().height));
            tableRows.forEach(([left, right], i) => { left.style.height = right.style.height = `${heights[i]}px`; });
        }
        const callback = afterAlignment;
        afterAlignment = undefined;
        callback?.();
    });
}
window.addEventListener('resize', () => alignTables());
main.addEventListener('load', event => {
    if (event.target.matches('img')) alignTables();
}, true);

function updateView() {
    const unified = view.value === 'unified';
    const splitScroll = rows.length > 0 && !unified && !sync.checked;
    const visibleRows = independent ? rows.map(row => entries.get(row).slots[panes.indexOf(activePane)]) : rows;
    const top = main.getBoundingClientRect().top;
    const first = visibleRows.findIndex(row => row.getClientRects().length && row.getBoundingClientRect().bottom > top);

    if (independent !== splitScroll) {
        independent = splitScroll;
        if (independent) {
            for (const { cells, slots } of entries.values()) {
                slots.forEach((slot, i) => {
                    slot.append(cells[i]);
                    panes[i].append(slot);
                });
            }
            main.append(...panes);
        } else {
            panes.forEach(pane => pane.remove());
            for (const [row, { cells }] of entries) row.append(...cells);
        }
    }
    comparison.classList.toggle('unified', unified);
    comparison.classList.toggle('independent', independent);
    mergeTables(unified);
    sync.disabled = unified;
    alignTables(() => {
        if (selected >= 0) revealSelection();
        else if (first >= 0 && independent) entries.get(rows[first]).slots.forEach(row => scrollToTarget(row, 'start'));
        else if (first >= 0) scrollToTarget(rows[first], 'start');
    });
}
view.addEventListener('change', updateView);
sync.addEventListener('change', updateView);
for (const id of ['hide', 'wrap']) {
    document.querySelector(`#${id}`).addEventListener('change', () => alignTables(revealSelection));
}
sidebar.querySelector(':scope > details').addEventListener('toggle', () => alignTables());

function resizeWith(handle, property, container, percent) {
    const min = Number(handle.getAttribute('aria-valuemin'));
    const max = Number(handle.getAttribute('aria-valuemax'));
    const unit = percent ? '%' : 'px';
    function set(value) {
        const width = Math.round(Math.min(max, Math.max(min, value)));
        handle.setAttribute('aria-valuenow', width);
        document.documentElement.style.setProperty(property, width + unit);
        alignTables();
    }
    handle.addEventListener('pointerdown', event => {
        if (event.button === 0) handle.setPointerCapture(event.pointerId);
    });
    handle.addEventListener('pointermove', event => {
        if (!handle.hasPointerCapture(event.pointerId)) return;
        const bounds = container.getBoundingClientRect();
        const offset = event.clientX - bounds.left;
        set(percent ? offset * 100 / bounds.width : offset);
    });
    handle.addEventListener('keydown', event => {
        if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
        event.preventDefault();
        const current = Number(handle.getAttribute('aria-valuenow'));
        const step = percent ? 5 : 12;
        set({ ArrowLeft: current - step, ArrowRight: current + step, Home: min, End: max }[event.key]);
    });
}
resizeWith(document.querySelector('#sidebar-resizer'), '--sidebar-width', workspace, false);
resizeWith(document.querySelector('#column-resizer'), '--base-width', comparison, true);
if (files.length) openFile(files[0]);
else loadComparison();
