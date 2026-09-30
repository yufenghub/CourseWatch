/**
 * CourseWatch Studio - Visual Timetable Manager & Multi-source Importer
 * Pure vanilla JavaScript, zero dependencies, completely offline-capable.
 */

(function () {
  'use strict';

  // =========================================================================
  // STATE MANAGEMENT
  // =========================================================================

  const STORAGE_KEY = 'coursewatch_data_v2';

  let state = {
    courses: [],
    semesterStart: getRecentMondayStr(),
    reminderMinutes: 10,
    previewWeek: 1,
    simTimeMinutes: 495, // 08:15 default
    simWeekday: new Date().getDay() === 0 ? 7 : new Date().getDay(),
    simMode: 'hero' // 'hero' or 'list'
  };

  // Standard university period time mappings
  const PERIOD_DEFINITIONS = [
    { num: 1, label: '第1节', start: '08:00', end: '08:45' },
    { num: 2, label: '第2节', start: '08:55', end: '09:40' },
    { num: 3, label: '第3节', start: '10:00', end: '10:45' },
    { num: 4, label: '第4节', start: '10:55', end: '11:40' },
    { num: 5, label: '第5节', start: '14:00', end: '14:45' },
    { num: 6, label: '第6节', start: '14:55', end: '15:40' },
    { num: 7, label: '第7节', start: '16:00', end: '16:45' },
    { num: 8, label: '第8节', start: '16:55', end: '17:40' },
    { num: 9, label: '第9节', start: '19:00', end: '19:45' },
    { num: 10, label: '第10节', start: '19:55', end: '20:40' },
    { num: 11, label: '第11节', start: '20:50', end: '21:35' },
    { num: 12, label: '第12节', start: '21:40', end: '22:25' }
  ];

  const WEEKDAY_NAMES = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

  // =========================================================================
  // INITIALIZATION
  // =========================================================================

  document.addEventListener('DOMContentLoaded', () => {
    loadSavedData();
    initSettingsBar();
    initTimetableGrid();
    initSimulator();
    initModals();
    initImportTabs();
    initActionButtons();

    // Initial render
    calculateCurrentAcademicWeek();
    renderAll();
  });

  function getRecentMondayStr(refDate = new Date()) {
    const d = new Date(refDate);
    const day = d.getDay();
    const diff = d.getDate() - day + (day === 0 ? -6 : 1);
    const monday = new Date(d.setDate(diff));
    return formatDateIso(monday);
  }

  function formatDateIso(date) {
    const y = date.getFullYear();
    const m = String(date.getMonth() + 1).padStart(2, '0');
    const d = String(date.getDate()).padStart(2, '0');
    return `${y}-${m}-${d}`;
  }

  function loadSavedData() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed.courses)) state.courses = parsed.courses;
        if (parsed.semesterStart) state.semesterStart = parsed.semesterStart;
        if (typeof parsed.reminderMinutes === 'number') state.reminderMinutes = parsed.reminderMinutes;
      } else {
        // Load default example courses
        state.courses = [
          { id: 101, name: '通信原理', room: '教2-301', teacher: '张教授', weekday: 1, startTime: '08:00', endTime: '09:35', weeks: '1-16' },
          { id: 102, name: '随机过程', room: '教3-205', teacher: '李老师', weekday: 3, startTime: '10:00', endTime: '11:35', weeks: '1-16' },
          { id: 103, name: '数字系统设计', room: '实验楼401', teacher: '王工', weekday: 5, startTime: '14:00', endTime: '15:35', weeks: '1-8,10-16' },
          { id: 104, name: '信号处理实验', room: '实验楼202', teacher: '赵老师', weekday: 2, startTime: '14:00', endTime: '16:30', weeks: '1-16(单)' }
        ];
      }
    } catch (e) {
      console.warn('Failed to load storage:', e);
    }
  }

  function saveData() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify({
        courses: state.courses,
        semesterStart: state.semesterStart,
        reminderMinutes: state.reminderMinutes
      }));
    } catch (e) {
      console.error('Storage save error:', e);
    }
  }

  function calculateCurrentAcademicWeek() {
    if (!state.semesterStart) return;
    const start = new Date(state.semesterStart + 'T00:00:00');
    const now = new Date();
    const diffDays = Math.floor((now - start) / (1000 * 60 * 60 * 24));
    let week = Math.floor(diffDays / 7) + 1;
    if (week < 1) week = 1;
    if (week > 25) week = 25;
    state.previewWeek = week;
  }

  // =========================================================================
  // SETTINGS BAR
  // =========================================================================

  function initSettingsBar() {
    const inputStart = document.getElementById('input-semester-start');
    const selectReminder = document.getElementById('select-reminder');
    const selectWeek = document.getElementById('select-filter-week');

    inputStart.value = state.semesterStart;
    selectReminder.value = state.reminderMinutes;

    // Populate weeks 1-25
    selectWeek.innerHTML = '';
    for (let i = 1; i <= 25; i++) {
      const opt = document.createElement('option');
      opt.value = i;
      opt.textContent = `第 ${i} 周 ${i === state.previewWeek ? '(当前实际教学周)' : ''}`;
      if (i === state.previewWeek) opt.selected = true;
      selectWeek.appendChild(opt);
    }

    inputStart.addEventListener('change', (e) => {
      const val = e.target.value;
      if (val) {
        state.semesterStart = val;
        calculateCurrentAcademicWeek();
        selectWeek.value = state.previewWeek;
        saveData();
        renderAll();
        showToast('开学日期已更新', 'info');
      }
    });

    selectReminder.addEventListener('change', (e) => {
      state.reminderMinutes = parseInt(e.target.value, 10);
      saveData();
      showToast(`已设置提前 ${state.reminderMinutes} 分钟提醒`, 'info');
    });

    selectWeek.addEventListener('change', (e) => {
      state.previewWeek = parseInt(e.target.value, 10);
      renderAll();
    });
  }

  // =========================================================================
  // TIMETABLE MATRIX RENDERING
  // =========================================================================

  function initTimetableGrid() {
    renderTimetableGrid();
  }

  function renderTimetableGrid() {
    const grid = document.getElementById('timetable-grid');
    grid.innerHTML = '';

    // Calculate dates for the preview week
    const mondayDate = getMondayOfAcademicWeek(state.semesterStart, state.previewWeek);
    const today = new Date();
    const todayStr = formatDateIso(today);

    // Row 0: Header corner (Time label)
    const corner = document.createElement('div');
    corner.className = 'grid-cell-header';
    corner.textContent = `第${state.previewWeek}周`;
    grid.appendChild(corner);

    // Row 0: Weekday headers
    for (let day = 1; day <= 7; day++) {
      const d = new Date(mondayDate);
      d.setDate(d.getDate() + (day - 1));
      const dateStr = `${d.getMonth() + 1}/${d.getDate()}`;
      const isToday = formatDateIso(d) === todayStr;

      const header = document.createElement('div');
      header.className = `grid-cell-header ${isToday ? 'is-today' : ''}`;
      header.innerHTML = `<div>${WEEKDAY_NAMES[day - 1]}</div><div style="font-size:0.7rem;font-weight:normal;opacity:0.8;">${dateStr}</div>`;
      grid.appendChild(header);
    }

    // Filter courses active in this previewWeek
    const activeCourses = state.courses.filter(c => isCourseActiveInWeek(c.weeks, state.previewWeek));

    // Rows 1-12: Time periods
    PERIOD_DEFINITIONS.forEach(period => {
      // Left time column
      const timeCell = document.createElement('div');
      timeCell.className = 'grid-cell-time';
      timeCell.innerHTML = `<span class="slot-num">${period.label}</span><span>${period.start}</span><span>${period.end}</span>`;
      grid.appendChild(timeCell);

      // 7 Weekday slots
      for (let day = 1; day <= 7; day++) {
        const slot = document.createElement('div');
        slot.className = 'grid-cell-slot';
        slot.dataset.weekday = day;
        slot.dataset.start = period.start;
        slot.dataset.end = period.end;

        // Check if any course covers this slot
        const coursesHere = activeCourses.filter(c => {
          return c.weekday === day && isTimeOverlapping(c.startTime, c.endTime, period.start, period.end);
        });

        // If this period matches the start time of a course, render the card
        coursesHere.forEach(c => {
          if (isStartingInPeriod(c.startTime, period.start, period.end)) {
            const card = document.createElement('div');
            const colorIdx = Math.abs(hashCode(c.name)) % 6;
            card.className = `course-card color-${colorIdx}`;
            card.innerHTML = `
              <div class="course-card-title">${escapeHtml(c.name)}</div>
              <div class="course-card-meta">
                ${c.room ? `<span class="course-card-badge">📍 ${escapeHtml(c.room)}</span>` : ''}
                ${c.teacher ? `<span class="course-card-badge">👤 ${escapeHtml(c.teacher)}</span>` : ''}
                <span class="course-card-badge">${c.startTime}-${c.endTime}</span>
              </div>
            `;
            card.addEventListener('click', (e) => {
              e.stopPropagation();
              openEditCourseModal(c);
            });
            slot.appendChild(card);
          }
        });

        // Click slot to add new course
        slot.addEventListener('click', () => {
          openAddCourseModal(day, period.start, period.end);
        });

        grid.appendChild(slot);
      }
    });

    // Update stats
    document.getElementById('stat-course-count').textContent = state.courses.length;
    document.getElementById('stat-slots-count').textContent = activeCourses.length;
  }

  function getMondayOfAcademicWeek(semesterStartStr, weekNum) {
    const base = new Date(semesterStartStr + 'T00:00:00');
    base.setDate(base.getDate() + (weekNum - 1) * 7);
    return base;
  }

  function isCourseActiveInWeek(weeksStr, weekNum) {
    if (!weeksStr) return true;
    const list = parseWeeks(weeksStr);
    return list.includes(weekNum);
  }

  function parseWeeks(input) {
    if (!input) return [];
    const s = input.replace(/，/g, ',').replace(/[－—～~至]/g, '-').replace(/（/g, '(').replace(/）/g, ')').replace(/周/g, '').replace(/\s+/g, '');
    const res = [];
    s.split(',').forEach(part => {
      if (!part) return;
      const oddOnly = part.includes('单') || part.toLowerCase().includes('odd');
      const evenOnly = part.includes('双') || part.toLowerCase().includes('even');
      const clean = part.replace(/[单双()]/g, '').replace(/odd|even/gi, '').trim();
      if (!clean) return;

      if (clean.includes('-')) {
        const [aStr, bStr] = clean.split('-');
        const a = parseInt(aStr, 10);
        const b = parseInt(bStr, 10);
        if (!isNaN(a) && !isNaN(b)) {
          const lo = Math.max(1, Math.min(a, b));
          const hi = Math.min(50, Math.max(a, b));
          for (let i = lo; i <= hi; i++) {
            if (oddOnly && i % 2 === 0) continue;
            if (evenOnly && i % 2 !== 0) continue;
            if (!res.includes(i)) res.push(i);
          }
        }
      } else {
        const w = parseInt(clean, 10);
        if (!isNaN(w) && w >= 1 && w <= 50) {
          if (oddOnly && w % 2 === 0) return;
          if (evenOnly && w % 2 !== 0) return;
          if (!res.includes(w)) res.push(w);
        }
      }
    });
    res.sort((a, b) => a - b);
    return res;
  }

  function timeToMin(timeStr) {
    const [h, m] = timeStr.split(':').map(Number);
    return h * 60 + m;
  }

  function isTimeOverlapping(s1, e1, s2, e2) {
    const a1 = timeToMin(s1), b1 = timeToMin(e1);
    const a2 = timeToMin(s2), b2 = timeToMin(e2);
    return Math.max(a1, a2) < Math.min(b1, b2);
  }

  function isStartingInPeriod(startTime, periodStart, periodEnd) {
    const t = timeToMin(startTime);
    const p1 = timeToMin(periodStart);
    const p2 = timeToMin(periodEnd);
    return t >= p1 && t < p2;
  }

  function hashCode(str) {
    let hash = 0;
    for (let i = 0; i < str.length; i++) {
      hash = ((hash << 5) - hash) + str.charCodeAt(i);
      hash |= 0;
    }
    return hash;
  }

  // =========================================================================
  // SMARTWATCH SIMULATOR
  // =========================================================================

  function initSimulator() {
    const slider = document.getElementById('slider-sim-time');
    const daySelect = document.getElementById('select-sim-day');
    const tabHero = document.getElementById('sim-tab-hero');
    const tabList = document.getElementById('sim-tab-list');

    daySelect.value = state.simWeekday;

    slider.addEventListener('input', (e) => {
      state.simTimeMinutes = parseInt(e.target.value, 10);
      updateSimulator();
    });

    daySelect.addEventListener('change', (e) => {
      state.simWeekday = parseInt(e.target.value, 10);
      updateSimulator();
    });

    document.querySelectorAll('.sim-quick-times button').forEach(btn => {
      btn.addEventListener('click', () => {
        const [h, m] = btn.dataset.time.split(':').map(Number);
        state.simTimeMinutes = h * 60 + m;
        slider.value = state.simTimeMinutes;
        updateSimulator();
      });
    });

    tabHero.addEventListener('click', () => {
      state.simMode = 'hero';
      tabHero.classList.add('active');
      tabList.classList.remove('active');
      document.getElementById('sim-hero-view').style.display = 'flex';
      document.getElementById('sim-list-view').style.display = 'none';
    });

    tabList.addEventListener('click', () => {
      state.simMode = 'list';
      tabList.classList.add('active');
      tabHero.classList.remove('active');
      document.getElementById('sim-hero-view').style.display = 'none';
      document.getElementById('sim-list-view').style.display = 'flex';
      renderSimList();
    });

    document.getElementById('sim-day-prev').addEventListener('click', () => {
      state.simWeekday = state.simWeekday > 1 ? state.simWeekday - 1 : 7;
      daySelect.value = state.simWeekday;
      updateSimulator();
    });

    document.getElementById('sim-day-next').addEventListener('click', () => {
      state.simWeekday = state.simWeekday < 7 ? state.simWeekday + 1 : 1;
      daySelect.value = state.simWeekday;
      updateSimulator();
    });
  }

  function updateSimulator() {
    const h = Math.floor(state.simTimeMinutes / 60);
    const m = state.simTimeMinutes % 60;
    const timeStr = `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;

    document.getElementById('sim-time-display').textContent = timeStr;
    document.getElementById('sim-hero-clock').textContent = timeStr;
    document.getElementById('sim-hero-date').textContent = `第 ${state.previewWeek} 周 · ${WEEKDAY_NAMES[state.simWeekday - 1]}`;

    // Compute active courses on this simulated weekday & week
    const dayCourses = state.courses
      .filter(c => c.weekday === state.simWeekday && isCourseActiveInWeek(c.weeks, state.previewWeek))
      .sort((a, b) => timeToMin(a.startTime) - timeToMin(b.startTime));

    // Find Ongoing vs Next Course
    const nowMin = state.simTimeMinutes;
    let ongoingCourse = null;
    let nextCourse = null;
    let nextAfterCurrent = null;

    for (let i = 0; i < dayCourses.length; i++) {
      const c = dayCourses[i];
      const startMin = timeToMin(c.startTime);
      const endMin = timeToMin(c.endTime);

      if (nowMin >= startMin && nowMin < endMin) {
        ongoingCourse = c;
        if (i + 1 < dayCourses.length) nextAfterCurrent = dayCourses[i + 1];
        break;
      } else if (nowMin < startMin) {
        if (!nextCourse) nextCourse = c;
      }
    }

    const heroCard = document.getElementById('sim-hero-card');
    const ongoingBlob = document.getElementById('watch-ongoing-blob');
    const badgeText = document.getElementById('sim-status-text');
    const titleEl = document.getElementById('sim-course-title');
    const roomEl = document.getElementById('sim-badge-room');
    const teacherEl = document.getElementById('sim-badge-teacher');
    const rangeEl = document.getElementById('sim-time-range');
    const countEl = document.getElementById('sim-countdown');
    const previewEl = document.getElementById('sim-next-preview');

    const hero = ongoingCourse || nextCourse;

    if (!hero) {
      // Empty state
      heroCard.classList.remove('is-ongoing');
      ongoingBlob.style.opacity = '0';
      badgeText.textContent = '今日无课 / 课程已结束';
      titleEl.textContent = dayCourses.length > 0 ? '今日课程已完成' : '今日无排课';
      roomEl.textContent = '☕ 放松休息';
      teacherEl.textContent = '';
      rangeEl.textContent = '-- : --';
      countEl.textContent = '好好享受自由时间吧';
      previewEl.textContent = '点击上方「今日课表」查看其他日期';
    } else if (ongoingCourse) {
      // Ongoing class
      heroCard.classList.add('is-ongoing');
      ongoingBlob.style.opacity = '0.7';
      badgeText.textContent = '正在上课';
      titleEl.textContent = ongoingCourse.name;
      roomEl.textContent = ongoingCourse.room ? `📍 ${ongoingCourse.room}` : '地点未填';
      teacherEl.textContent = ongoingCourse.teacher ? `👤 ${ongoingCourse.teacher}` : '';
      teacherEl.style.display = ongoingCourse.teacher ? 'inline-block' : 'none';
      rangeEl.textContent = `${ongoingCourse.startTime} — ${ongoingCourse.endTime}`;

      const remMin = timeToMin(ongoingCourse.endTime) - nowMin;
      countEl.textContent = remMin <= 1 ? '即将下课' : `距下课还有 ${remMin} 分钟`;

      if (nextAfterCurrent) {
        previewEl.textContent = `下一节: ${nextAfterCurrent.name} · ${nextAfterCurrent.startTime}`;
      } else {
        previewEl.textContent = '今日最后一节课';
      }
    } else {
      // Next upcoming class
      heroCard.classList.remove('is-ongoing');
      ongoingBlob.style.opacity = '0';
      badgeText.textContent = '下一节课';
      titleEl.textContent = nextCourse.name;
      roomEl.textContent = nextCourse.room ? `📍 ${nextCourse.room}` : '地点未填';
      teacherEl.textContent = nextCourse.teacher ? `👤 ${nextCourse.teacher}` : '';
      teacherEl.style.display = nextCourse.teacher ? 'inline-block' : 'none';
      rangeEl.textContent = `${nextCourse.startTime} — ${nextCourse.endTime}`;

      const waitMin = timeToMin(nextCourse.startTime) - nowMin;
      countEl.textContent = waitMin <= 1 ? '即将开始上课' : `还有 ${waitMin} 分钟上课`;

      previewEl.textContent = `今日共 ${dayCourses.length} 节课`;
    }

    if (state.simMode === 'list') {
      renderSimList();
    }
  }

  function renderSimList() {
    const listEl = document.getElementById('sim-list-items');
    listEl.innerHTML = '';

    document.getElementById('sim-list-day-title').textContent = `${WEEKDAY_NAMES[state.simWeekday - 1]} · 今日课表`;

    const dayCourses = state.courses
      .filter(c => c.weekday === state.simWeekday && isCourseActiveInWeek(c.weeks, state.previewWeek))
      .sort((a, b) => timeToMin(a.startTime) - timeToMin(b.startTime));

    if (dayCourses.length === 0) {
      listEl.innerHTML = `<div style="text-align:center;padding:30px 10px;font-size:0.8rem;color:rgba(255,255,255,0.5);">这一天没有课程</div>`;
      return;
    }

    const nowMin = state.simTimeMinutes;
    dayCourses.forEach(c => {
      const sMin = timeToMin(c.startTime);
      const eMin = timeToMin(c.endTime);

      let statusClass = '';
      let statusTag = '待上课';
      if (nowMin >= sMin && nowMin < eMin) {
        statusClass = 'is-ongoing';
        statusTag = '进行中';
      } else if (nowMin >= eMin) {
        statusClass = 'is-finished';
        statusTag = '已结束';
      }

      const item = document.createElement('div');
      item.className = `w-item-card ${statusClass}`;
      item.innerHTML = `
        <div class="w-item-top">
          <span>${c.startTime} — ${c.endTime}</span>
          <span class="w-item-tag">${statusTag}</span>
        </div>
        <div class="w-item-name">${escapeHtml(c.name)}</div>
        <div class="w-item-loc">${c.room ? '📍 ' + escapeHtml(c.room) : ''} ${c.teacher ? '👤 ' + escapeHtml(c.teacher) : ''}</div>
      `;
      listEl.appendChild(item);
    });
  }

  // =========================================================================
  // COURSE MODALS (ADD & EDIT)
  // =========================================================================

  function initModals() {
    const modalCourse = document.getElementById('modal-course');
    const formCourse = document.getElementById('form-course');

    document.getElementById('btn-add-course').addEventListener('click', () => {
      openAddCourseModal();
    });

    document.getElementById('btn-close-course').addEventListener('click', () => modalCourse.close());
    document.getElementById('btn-cancel-course').addEventListener('click', () => modalCourse.close());

    // Time presets inside modal
    document.querySelectorAll('.time-presets button').forEach(btn => {
      btn.addEventListener('click', () => {
        document.getElementById('course-start-time').value = btn.dataset.start;
        document.getElementById('course-end-time').value = btn.dataset.end;
      });
    });

    // Week presets inside modal
    document.querySelectorAll('.week-presets button').forEach(btn => {
      btn.addEventListener('click', () => {
        document.getElementById('course-weeks').value = btn.dataset.week;
      });
    });

    // Course form submit
    formCourse.addEventListener('submit', (e) => {
      e.preventDefault();
      const idVal = document.getElementById('course-edit-id').value;
      const course = {
        id: idVal ? parseInt(idVal, 10) : Date.now(),
        name: document.getElementById('course-name').value.trim(),
        weekday: parseInt(document.getElementById('course-weekday').value, 10),
        room: document.getElementById('course-room').value.trim(),
        teacher: document.getElementById('course-teacher').value.trim(),
        startTime: document.getElementById('course-start-time').value,
        endTime: document.getElementById('course-end-time').value,
        weeks: document.getElementById('course-weeks').value.trim() || '1-16'
      };

      if (!course.name) return;

      if (idVal) {
        const idx = state.courses.findIndex(c => c.id === course.id);
        if (idx >= 0) state.courses[idx] = course;
      } else {
        state.courses.push(course);
      }

      saveData();
      renderAll();
      modalCourse.close();
      showToast('课程已保存', 'success');
    });

    // Delete course
    document.getElementById('btn-delete-course').addEventListener('click', () => {
      const idVal = parseInt(document.getElementById('course-edit-id').value, 10);
      if (confirm('确认删除这门课程吗？')) {
        state.courses = state.courses.filter(c => c.id !== idVal);
        saveData();
        renderAll();
        modalCourse.close();
        showToast('课程已删除', 'info');
      }
    });
  }

  function openAddCourseModal(weekday = 1, start = '08:00', end = '09:35') {
    document.getElementById('modal-course-title').textContent = '添加课程';
    document.getElementById('course-edit-id').value = '';
    document.getElementById('course-name').value = '';
    document.getElementById('course-weekday').value = weekday;
    document.getElementById('course-room').value = '';
    document.getElementById('course-teacher').value = '';
    document.getElementById('course-start-time').value = start;
    document.getElementById('course-end-time').value = end;
    document.getElementById('course-weeks').value = '1-16';
    document.getElementById('btn-delete-course').style.display = 'none';

    document.getElementById('modal-course').showModal();
  }

  function openEditCourseModal(course) {
    document.getElementById('modal-course-title').textContent = '编辑课程';
    document.getElementById('course-edit-id').value = course.id;
    document.getElementById('course-name').value = course.name;
    document.getElementById('course-weekday').value = course.weekday;
    document.getElementById('course-room').value = course.room || '';
    document.getElementById('course-teacher').value = course.teacher || '';
    document.getElementById('course-start-time').value = course.startTime;
    document.getElementById('course-end-time').value = course.endTime;
    document.getElementById('course-weeks').value = course.weeks;
    document.getElementById('btn-delete-course').style.display = 'block';

    document.getElementById('modal-course').showModal();
  }

  // =========================================================================
  // MULTI-SOURCE SMART IMPORT
  // =========================================================================

  function initImportTabs() {
    const modalImport = document.getElementById('modal-import');
    document.getElementById('btn-import-modal').addEventListener('click', () => {
      document.getElementById('textarea-md').value = generateMarkdown();
      modalImport.showModal();
    });

    document.getElementById('btn-close-import').addEventListener('click', () => modalImport.close());
    document.getElementById('btn-cancel-import').addEventListener('click', () => modalImport.close());

    // Switch tabs
    document.querySelectorAll('.modal-tab').forEach(tab => {
      tab.addEventListener('click', () => {
        document.querySelectorAll('.modal-tab').forEach(t => t.classList.remove('active'));
        document.querySelectorAll('.tab-pane').forEach(p => p.classList.remove('active'));

        tab.classList.add('active');
        document.getElementById(tab.dataset.tab).classList.add('active');
      });
    });

    // Sample button
    document.getElementById('btn-load-sample').addEventListener('click', () => {
      document.getElementById('textarea-md').value =
`---
semester_start: 2026-09-07
reminder_minutes: 10
---

# CourseWatch 课表

| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |
| --- | --- | --- | --- | --- | --- | --- |
| 通信原理 | 教2-301 | 张教授 | 周一 | 08:00 | 09:35 | 1-16 |
| 随机过程 | 教3-205 | 李老师 | 周三 | 10:00 | 11:35 | 1-16 |
| 数字系统设计 | 实验楼401 | 王工 | 周五 | 14:00 | 15:35 | 1-8,10-16 |
| 信号处理实验 | 实验楼202 | 赵老师 | 周二 | 14:00 | 16:30 | 1-16(单) |`;
      showToast('已加载示例课表', 'info');
    });

    // File input for .md
    document.getElementById('file-input-md').addEventListener('change', (e) => {
      const file = e.target.files[0];
      if (!file) return;
      const reader = new FileReader();
      reader.onload = (evt) => {
        document.getElementById('textarea-md').value = evt.target.result;
        showToast('已读取 Markdown 文件', 'success');
      };
      reader.readAsText(file);
    });

    // File input for .json
    document.getElementById('file-input-json').addEventListener('change', (e) => {
      const file = e.target.files[0];
      if (!file) return;
      const reader = new FileReader();
      reader.onload = (evt) => {
        document.getElementById('textarea-json').value = evt.target.result;
        showToast('已读取 JSON 文件', 'success');
      };
      reader.readAsText(file);
    });

    // Drag and drop for .ics
    const dropZone = document.getElementById('drop-zone-ics');
    ['dragenter', 'dragover'].forEach(name => {
      dropZone.addEventListener(name, (e) => { e.preventDefault(); dropZone.classList.add('dragover'); });
    });
    ['dragleave', 'drop'].forEach(name => {
      dropZone.addEventListener(name, (e) => { e.preventDefault(); dropZone.classList.remove('dragover'); });
    });
    dropZone.addEventListener('drop', (e) => {
      const file = e.dataTransfer.files[0];
      if (file) handleIcsFile(file);
    });
    document.getElementById('file-input-ics').addEventListener('change', (e) => {
      const file = e.target.files[0];
      if (file) handleIcsFile(file);
    });

    // Do import button
    document.getElementById('btn-do-import').addEventListener('click', () => {
      const activeTab = document.querySelector('.modal-tab.active').dataset.tab;
      let imported = null;

      try {
        if (activeTab === 'tab-md') {
          imported = parseMarkdown(document.getElementById('textarea-md').value);
        } else if (activeTab === 'tab-ics') {
          if (cachedIcsParsed) imported = cachedIcsParsed;
          else throw new Error('请先选择或拖拽 .ics 日历文件');
        } else if (activeTab === 'tab-json') {
          imported = parseJsonSchedule(document.getElementById('textarea-json').value);
        } else if (activeTab === 'tab-excel') {
          imported = parseExcelTable(document.getElementById('textarea-excel').value);
        }

        if (imported && imported.courses && imported.courses.length > 0) {
          state.courses = imported.courses;
          if (imported.semesterStart) {
            state.semesterStart = imported.semesterStart;
            document.getElementById('input-semester-start').value = state.semesterStart;
          }
          if (typeof imported.reminderMinutes === 'number') {
            state.reminderMinutes = imported.reminderMinutes;
            document.getElementById('select-reminder').value = state.reminderMinutes;
          }

          calculateCurrentAcademicWeek();
          document.getElementById('select-filter-week').value = state.previewWeek;

          saveData();
          renderAll();
          modalImport.close();
          showToast(`成功导入 ${imported.courses.length} 门课程！`, 'success');
        } else {
          showToast('未能解析出课程数据，请检查格式', 'error');
        }
      } catch (err) {
        showToast(err.message || '导入解析失败', 'error');
      }
    });
  }

  let cachedIcsParsed = null;

  function handleIcsFile(file) {
    const reader = new FileReader();
    reader.onload = (e) => {
      try {
        const text = e.target.result;
        cachedIcsParsed = parseIcsContent(text);
        const info = document.getElementById('ics-preview-info');
        info.style.display = 'block';
        info.textContent = `✅ 已解析 ${file.name}：共识别出 ${cachedIcsParsed.courses.length} 门循环课程，开学周一：${cachedIcsParsed.semesterStart}`;
      } catch (err) {
        showToast('解析 .ics 文件失败: ' + err.message, 'error');
      }
    };
    reader.readAsText(file);
  }

  // =========================================================================
  // PARSERS (MARKDOWN, ICS, JSON, EXCEL)
  // =========================================================================

  function parseMarkdown(text) {
    if (!text) return null;
    let semesterStart = state.semesterStart;
    let reminderMinutes = state.reminderMinutes;
    const courses = [];

    const lines = text.split(/\r?\n/);
    let inFrontMatter = false;
    let frontMatterSeen = false;

    let colName = 0, colRoom = 1, colTeacher = -1, colWeekday = 2, colStart = 3, colEnd = 4, colWeeks = 5;
    let headerMapped = false;
    let row = 0;

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i].trim();
      if (line === '---') {
        if (!frontMatterSeen) {
          frontMatterSeen = true;
          inFrontMatter = true;
        } else if (inFrontMatter) {
          inFrontMatter = false;
        }
        continue;
      }

      if (inFrontMatter) {
        const colon = line.indexOf(':');
        if (colon > 0) {
          const key = line.substring(0, colon).trim().toLowerCase();
          const val = line.substring(colon + 1).trim();
          if (key === 'semester_start' && /^\d{4}-\d{2}-\d{2}$/.test(val)) semesterStart = val;
          if (key === 'reminder_minutes') {
            const parsed = Number(val);
            if (Number.isInteger(parsed) && parsed >= 0 && parsed <= 180) reminderMinutes = parsed;
          }
        }
        continue;
      }

      if (!line.includes('|')) continue;
      let clean = line;
      if (clean.startsWith('|')) clean = clean.substring(1);
      if (clean.endsWith('|')) clean = clean.substring(0, clean.length - 1);

      const rawCols = clean.split(/(?<!\\)\|/).map(s => s.trim());
      if (rawCols.length < 4) continue;

      // Skip separator row like | --- | --- |
      if (rawCols.every(c => c.replace(/[:-]/g, '').trim() === '')) continue;

      // Header row mapping
      if (!headerMapped && isHeaderCandidate(rawCols)) {
        colName = -1; colRoom = -1; colTeacher = -1; colWeekday = -1; colStart = -1; colEnd = -1; colWeeks = -1;
        rawCols.forEach((col, idx) => {
          const c = col.toLowerCase().replace(/\s+/g, '');
          if (/^(课程|课程名称|科目|课名|course|name)$/.test(c)) colName = idx;
          else if (/^(地点|教室|上课地点|room|location)$/.test(c)) colRoom = idx;
          else if (/^(教师|老师|任课教师|teacher|prof)$/.test(c)) colTeacher = idx;
          else if (/^(星期|周几|星期几|weekday|day)$/.test(c)) colWeekday = idx;
          else if (/^(开始|开始时间|上课|start|start_time)$/.test(c)) colStart = idx;
          else if (/^(结束|结束时间|下课|end|end_time)$/.test(c)) colEnd = idx;
          else if (/^(周次|周数|上课周|weeks|week)$/.test(c)) colWeeks = idx;
        });

        if (colName === -1) colName = 0;
        if (colRoom === -1) colRoom = 1;
        if (colWeekday === -1) colWeekday = 2;
        if (colStart === -1) colStart = 3;
        if (colEnd === -1) colEnd = 4;
        if (colWeeks === -1) colWeeks = rawCols.length > 5 ? 5 : -1;

        headerMapped = true;
        continue;
      }

      const name = rawCols[colName] || '';
      if (!name || isHeaderCandidate(rawCols)) continue;

      const weekday = parseWeekday(rawCols[colWeekday]);
      if (weekday < 1 || weekday > 7) continue;

      const start = normalizeTime(rawCols[colStart]);
      const end = normalizeTime(rawCols[colEnd]);
      if (!/^\d{2}:\d{2}$/.test(start) || !/^\d{2}:\d{2}$/.test(end)) continue;

      courses.push({
        id: stableId(name, row++),
        name: name.replace(/\\\|/g, '|'),
        room: (rawCols[colRoom] || '').replace(/\\\|/g, '|'),
        teacher: colTeacher >= 0 ? (rawCols[colTeacher] || '').replace(/\\\|/g, '|') : '',
        weekday: weekday,
        startTime: start,
        endTime: end,
        weeks: colWeeks >= 0 ? rawCols[colWeeks] : '1-20'
      });
    }

    return { courses, semesterStart, reminderMinutes };
  }

  function isHeaderCandidate(cols) {
    const c0 = (cols[0] || '').replace(/\s+/g, '').toLowerCase();
    return /^(课程|课程名称|科目|课名|course|name)$/.test(c0);
  }

  function parseWeekday(raw) {
    if (!raw) return -1;
    const s = raw.toLowerCase().replace(/星期|周|礼拜/g, '').trim();
    switch (s) {
      case '一': case '1': case 'mon': case 'monday': return 1;
      case '二': case '2': case 'tue': case 'tuesday': return 2;
      case '三': case '3': case 'wed': case 'wednesday': return 3;
      case '四': case '4': case 'thu': case 'thursday': return 4;
      case '五': case '5': case 'fri': case 'friday': return 5;
      case '六': case '6': case 'sat': case 'saturday': return 6;
      case '日': case '天': case '7': case 'sun': case 'sunday': return 7;
      default: return -1;
    }
  }

  function normalizeTime(raw) {
    if (!raw) return '';
    const s = raw.trim();
    if (/^\d:\d{2}$/.test(s)) return '0' + s;
    return s;
  }

  function stableId(name, row) {
    return Math.abs(hashCode(name + row)) || (row + 1000);
  }

  // Parse iCalendar (.ics)
  function parseIcsContent(icsText) {
    const entries = [];
    const unfolded = icsText.replace(/\r?\n[ \t]/g, '');
    const blocks = unfolded.split(/BEGIN:VEVENT/i).slice(1);
    const weekdayCodes = ['MO', 'TU', 'WE', 'TH', 'FR', 'SA', 'SU'];
    const dayMs = 86400000;
    const dayNumber = d => Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / dayMs;
    const parseDateTime = raw => {
      const m = (raw || '').match(/^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})?(Z)?$/);
      if (!m) return null; // all-day events are not lessons
      const d = m[7]
        ? new Date(Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0)))
        : new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0));
      return Number.isNaN(d.getTime()) ? null : d;
    };
    const field = (block, name) => {
      const line = block.split(/\r?\n/).find(s => s.toUpperCase().startsWith(name + ':') || s.toUpperCase().startsWith(name + ';'));
      return line ? line.slice(line.indexOf(':') + 1).trim() : '';
    };
    const decodeText = s => s.replace(/\\n/gi, ' ').replace(/\\([,;\\])/g, '$1');

    for (const block of blocks) {
      const event = block.split(/END:VEVENT/i)[0];
      const start = parseDateTime(field(event, 'DTSTART'));
      const end = parseDateTime(field(event, 'DTEND'));
      const name = decodeText(field(event, 'SUMMARY'));
      if (!start || !end || !name || end <= start) continue;
      const startTime = `${String(start.getHours()).padStart(2, '0')}:${String(start.getMinutes()).padStart(2, '0')}`;
      const endTime = `${String(end.getHours()).padStart(2, '0')}:${String(end.getMinutes()).padStart(2, '0')}`;
      const rule = field(event, 'RRULE');
      const options = Object.fromEntries(rule.split(';').filter(Boolean).map(part => part.split('=')));
      if (rule && options.FREQ !== 'WEEKLY') continue;
      const interval = Math.max(1, parseInt(options.INTERVAL || '1', 10) || 1);
      const limit = options.COUNT ? Math.max(1, parseInt(options.COUNT, 10) || 1) : 60;
      const until = options.UNTIL ? parseDateTime(options.UNTIL) || new Date(
        +options.UNTIL.slice(0, 4), +options.UNTIL.slice(4, 6) - 1, +options.UNTIL.slice(6, 8), 23, 59) : null;
      const byDays = options.BYDAY ? options.BYDAY.split(',').map(code => weekdayCodes.indexOf(code) + 1).filter(Boolean)
        : [start.getDay() || 7];
      byDays.sort((a, b) => a - b);
      const monday = new Date(start.getFullYear(), start.getMonth(), start.getDate() - (start.getDay() || 7) + 1);
      const excluded = new Set(field(event, 'EXDATE').split(',').map(value => {
        const d = parseDateTime(value);
        return d ? dayNumber(d) : -1;
      }));
      const dates = [];
      let occurrences = 0;
      for (let cycle = 0; cycle < 60 && occurrences < limit; cycle++) {
        for (const weekday of byDays) {
          const date = new Date(monday.getFullYear(), monday.getMonth(), monday.getDate() + cycle * interval * 7 + weekday - 1);
          if (date < new Date(start.getFullYear(), start.getMonth(), start.getDate())) continue;
          if (until && dayNumber(date) > dayNumber(until)) break;
          occurrences++;
          if (!excluded.has(dayNumber(date))) dates.push(date);
          if (occurrences >= limit) break;
        }
        if (!rule || (until && dayNumber(monday) + cycle * interval * 7 > dayNumber(until))) break;
      }
      for (const date of dates) {
        entries.push({ name, room: decodeText(field(event, 'LOCATION')),
          teacher: extractTeacherFromDesc(decodeText(field(event, 'DESCRIPTION'))),
          weekday: date.getDay() || 7, startTime, endTime, date });
      }
    }

    const earliest = entries.reduce((min, e) => !min || e.date < min ? e.date : min, null);
    const semesterStart = earliest ? getRecentMondayStr(earliest) : state.semesterStart;
    const semesterDay = dayNumber(new Date(semesterStart + 'T00:00:00'));
    const grouped = new Map();
    for (const e of entries) {
      const week = Math.floor((dayNumber(e.date) - semesterDay) / 7) + 1;
      if (week < 1 || week > 60) continue;
      const key = JSON.stringify([e.name, e.room, e.teacher, e.weekday, e.startTime, e.endTime]);
      if (!grouped.has(key)) grouped.set(key, { ...e, weeks: new Set() });
      grouped.get(key).weeks.add(week);
    }
    const courses = [...grouped.values()].map((e, idx) => ({
      id: stableId(e.name, idx), name: e.name, room: e.room, teacher: e.teacher,
      weekday: e.weekday, startTime: e.startTime, endTime: e.endTime,
      weeks: [...e.weeks].sort((a, b) => a - b).join(',')
    }));
    return { courses, semesterStart, reminderMinutes: state.reminderMinutes };
  }

  function extractTeacherFromDesc(desc) {
    if (!desc) return '';
    const m = desc.match(/(教师|老师|任课教师|授课老师)[：:\s]*([^\s,;，；]+)/);
    return m ? m[2] : '';
  }

  // Parse JSON
  function parseJsonSchedule(text) {
    const data = JSON.parse(text);
    let courses = [];
    let semesterStart = state.semesterStart;
    let reminder = state.reminderMinutes;

    if (Array.isArray(data)) {
      courses = data;
    } else {
      if (data.semester_start) semesterStart = data.semester_start;
      if (Number.isInteger(data.reminder_minutes)) reminder = data.reminder_minutes;
      courses = data.courses || [];
    }

    // Adapt WakeUp course format if detected
    const adapted = courses.map((item, idx) => {
      let weekday = item.weekday || item.day || 1;
      let start = item.startTime;
      let end = item.endTime;

      // WakeUp format often uses start/step section numbers
      if (!start && item.start) {
        const periodIdx = parseInt(item.start, 10) - 1;
        const step = parseInt(item.step, 10) || 2;
        const startPeriod = PERIOD_DEFINITIONS[periodIdx] || PERIOD_DEFINITIONS[0];
        const endPeriod = PERIOD_DEFINITIONS[Math.min(PERIOD_DEFINITIONS.length - 1, periodIdx + step - 1)] || PERIOD_DEFINITIONS[1];
        start = startPeriod.start;
        end = endPeriod.end;
      }

      let weeks = item.weeks || '1-16';
      if (!item.weeks && item.startWeek && item.endWeek) {
        weeks = `${item.startWeek}-${item.endWeek}`;
        if (item.type === 1) weeks += '(单)';
        if (item.type === 2) weeks += '(双)';
      }

      return {
        id: item.id || stableId(item.name || '未命名', idx),
        name: item.name || '未命名课程',
        room: item.room || '',
        teacher: item.teacher || '',
        weekday: weekday,
        startTime: normalizeTime(start || '08:00'),
        endTime: normalizeTime(end || '09:35'),
        weeks: weeks
      };
    });

    return { courses: adapted, semesterStart, reminderMinutes: reminder };
  }

  // Parse Excel / Tab-separated Table Paste
  function parseExcelTable(text) {
    if (!text) return null;
    const lines = text.trim().split(/\r?\n/);
    const courses = [];

    lines.forEach((line, idx) => {
      const parts = line.split(/[\t,]/).map(s => s.trim());
      if (parts.length < 3) return;

      // Guess fields: Name, Room, Weekday, Start, End, Weeks
      let name = parts[0];
      let room = parts.length > 1 ? parts[1] : '';
      let weekday = 1;
      let start = '08:00';
      let end = '09:35';
      let weeks = '1-16';

      for (let i = 1; i < parts.length; i++) {
        const p = parts[i];
        const wd = parseWeekday(p);
        if (wd > 0) { weekday = wd; continue; }
        if (/^\d{1,2}:\d{2}$/.test(p)) {
          if (start === '08:00') start = normalizeTime(p);
          else end = normalizeTime(p);
          continue;
        }
        if (/^\d{1,2}-\d{1,2}/.test(p)) {
          weeks = p;
        }
      }

      if (name && !isHeaderCandidate(parts)) {
        courses.push({
          id: stableId(name, idx),
          name: name,
          room: room,
          teacher: '',
          weekday: weekday,
          startTime: start,
          endTime: end,
          weeks: weeks
        });
      }
    });

    return { courses, semesterStart: state.semesterStart, reminderMinutes: state.reminderMinutes };
  }

  // =========================================================================
  // EXPORT & ADB ACTIONS
  // =========================================================================

  function initActionButtons() {
    const watchUrlInput = document.getElementById('input-watch-url');
    watchUrlInput.value = localStorage.getItem('coursewatch_watch_url') || '';
    document.getElementById('btn-send-wifi').addEventListener('click', () => {
      if (state.courses.length === 0) {
        showToast('请先添加或导入课程', 'error');
        return;
      }
      let watchUrl;
      try {
        watchUrl = new URL(watchUrlInput.value.trim());
        if (watchUrl.protocol !== 'http:' || watchUrl.port !== '8765' ||
            watchUrl.username || watchUrl.password) throw new Error();
      } catch (_) {
        showToast('请输入手表上显示的完整 http:// 地址（端口 8765）', 'error');
        return;
      }
      localStorage.setItem('coursewatch_watch_url', watchUrl.origin);
      // A normal form can submit across origins, including from a local file.
      // The watch returns its validation result in a new tab while edits stay open.
      const form = document.createElement('form');
      form.method = 'POST';
      form.action = watchUrl.origin + '/upload';
      form.target = '_blank';
      form.style.display = 'none';
      const content = document.createElement('textarea');
      content.name = 'schedule_text';
      content.value = generateMarkdown();
      form.appendChild(content);
      document.body.appendChild(form);
      form.submit();
      form.remove();
      showToast('已打开传输结果页面，请检查手表返回的校验结果', 'info');
    });

    // Export .md file download
    document.getElementById('btn-export-md').addEventListener('click', () => {
      const md = generateMarkdown();
      downloadFile(md, 'schedule.md', 'text/markdown');
      showToast('已导出 schedule.md 文件', 'success');
    });

    // Copy .md
    document.getElementById('btn-copy-md').addEventListener('click', () => {
      const md = generateMarkdown();
      copyToClipboard(md, 'schedule.md 内容已复制到剪贴板！');
    });

  }

  function generateMarkdown() {
    let md = `---\nsemester_start: ${state.semesterStart}\nreminder_minutes: ${state.reminderMinutes}\n---\n\n`;
    md += `# CourseWatch 课表\n\n`;
    md += `| 课程 | 地点 | 教师 | 星期 | 开始 | 结束 | 周次 |\n`;
    md += `| --- | --- | --- | --- | --- | --- | --- |\n`;

    const sorted = [...state.courses].sort((a, b) => {
      if (a.weekday !== b.weekday) return a.weekday - b.weekday;
      return timeToMin(a.startTime) - timeToMin(b.startTime);
    });

    sorted.forEach(c => {
      const dayName = WEEKDAY_NAMES[c.weekday - 1];
      const escName = (c.name || '').replace(/\|/g, '\\|');
      const escRoom = (c.room || '').replace(/\|/g, '\\|');
      const escTeacher = (c.teacher || '').replace(/\|/g, '\\|');
      md += `| ${escName} | ${escRoom} | ${escTeacher} | ${dayName} | ${c.startTime} | ${c.endTime} | ${c.weeks} |\n`;
    });

    return md;
  }

  function downloadFile(content, fileName, mimeType) {
    const blob = new Blob([content], { type: mimeType });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  }

  function copyToClipboard(text, successMsg) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(() => showToast(successMsg, 'success'))
        .catch(() => fallbackCopy(text, successMsg));
    } else {
      fallbackCopy(text, successMsg);
    }
  }

  function fallbackCopy(text, successMsg) {
    const ta = document.createElement('textarea');
    ta.value = text;
    document.body.appendChild(ta);
    ta.select();
    document.execCommand('copy');
    document.body.removeChild(ta);
    showToast(successMsg, 'success');
  }

  // =========================================================================
  // TOAST NOTIFICATIONS & UTILS
  // =========================================================================

  function showToast(message, type = 'info') {
    const container = document.getElementById('toast-container');
    const toast = document.createElement('div');
    toast.className = `toast ${type}`;
    toast.textContent = message;
    container.appendChild(toast);

    setTimeout(() => {
      toast.style.transition = 'opacity 0.3s, transform 0.3s';
      toast.style.opacity = '0';
      toast.style.transform = 'translateY(10px)';
      setTimeout(() => toast.remove(), 300);
    }, 2800);
  }

  function escapeHtml(str) {
    if (!str) return '';
    return str.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  function renderAll() {
    renderTimetableGrid();
    updateSimulator();
  }

})();
