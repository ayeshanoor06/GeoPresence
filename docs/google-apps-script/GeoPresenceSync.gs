/**
 * GeoPresence -> Google Sheets sync.
 * Paste this whole file into Extensions > Apps Script of the Google Sheet that should
 * receive the attendance. Run setup() once, then deploy it as a Web app.
 * There is no secret in this file: setup() creates the token and keeps it in Script properties.
 */

var SCRIPT_VERSION = 1;
var MAX_ROWS = 500;

// Column order of every class tab. The app sends one value for each key except syncedAt.
var COLUMNS = [
  ['date', 'Date'],
  ['className', 'Class'],
  ['classCode', 'Code'],
  ['section', 'Section'],
  ['rollNo', 'Roll no'],
  ['studentName', 'Student'],
  ['status', 'Status'],
  ['origin', 'Origin'],
  ['teacherEdited', 'Teacher edited'],
  ['changedBy', 'Changed by'],
  ['note', 'Note'],
  ['markedAt', 'Marked at'],
  ['sessionId', 'Session ID'],
  ['studentId', 'Student ID'],
  ['syncedAt', 'Last synced']
];
var SESSION_COL = 12;   // position of sessionId in COLUMNS (from 0)
var STUDENT_COL = 13;   // position of studentId in COLUMNS (from 0)

/** Run this once from the editor. It prints the secret token in the Execution log. */
function setup() {
  var props = PropertiesService.getScriptProperties();
  props.setProperty('SHEET_ID', SpreadsheetApp.getActiveSpreadsheet().getId());
  if (!props.getProperty('TOKEN')) props.setProperty('TOKEN', newToken_());
  console.log('Secret token (paste it into GeoPresence): ' + props.getProperty('TOKEN'));
}

/** Run this if the token was leaked. The old token stops working immediately. */
function resetToken() {
  PropertiesService.getScriptProperties().deleteProperty('TOKEN');
  setup();
}

function newToken_() {
  return Utilities.getUuid().replace(/-/g, '');
}

function doGet() {
  return reply_({ ok: true, message: 'GeoPresence sync is running.' });
}

function doPost(e) {
  var body;
  try {
    body = JSON.parse(e.postData.contents);
  } catch (err) {
    return fail_('BAD_REQUEST', 'The request was not valid JSON.');
  }

  try {
    var props = PropertiesService.getScriptProperties();
    var token = props.getProperty('TOKEN');
    var sheetId = props.getProperty('SHEET_ID');
    if (!token || !sheetId) return fail_('NOT_SET_UP', 'Run setup() once in the Apps Script editor.');
    if (!body || body.token !== token) return fail_('BAD_TOKEN', 'The secret token is wrong.');

    if (body.action === 'ping') {
      return reply_({
        ok: true,
        version: SCRIPT_VERSION,
        sheetName: SpreadsheetApp.openById(sheetId).getName()
      });
    }
    if (body.action === 'upsert') return upsert_(sheetId, body);
    return fail_('BAD_REQUEST', 'Unknown action.');
  } catch (err) {
    console.error(err);
    return fail_('SERVER_ERROR', String(err && err.message ? err.message : err));
  }
}

function upsert_(sheetId, body) {
  var rows = body.rows;
  if (!Array.isArray(rows) || rows.length === 0 || rows.length > MAX_ROWS) {
    return fail_('BAD_REQUEST', 'Expected 1 to ' + MAX_ROWS + ' rows.');
  }
  for (var i = 0; i < rows.length; i++) {
    if (!rows[i] || !rows[i].sessionId || !rows[i].studentId) {
      return fail_('BAD_REQUEST', 'Every row needs a sessionId and a studentId.');
    }
  }

  // Only one request may read and write the sheet at a time. Without this, two requests
  // could both decide that a row is missing and add it twice.
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(20000)) return fail_('BUSY', 'The sheet is busy. Try again.');
  try {
    var sheet = openTab_(SpreadsheetApp.openById(sheetId), body.tab);
    if (!sheet) {
      return fail_('SHEET_CHANGED', 'The first ' + COLUMNS.length + ' column headings of tab "' +
        tabName_(body.tab) + '" were changed. Restore them or rename that tab, then sync again.');
    }

    // Row number of every sessionId + studentId that is already in the tab.
    var last = sheet.getLastRow();
    var rowOf = {};
    if (last > 1) {
      var keys = sheet.getRange(2, SESSION_COL + 1, last - 1, 2).getValues();
      for (var k = 0; k < keys.length; k++) rowOf[key_(keys[k][0], keys[k][1])] = k + 2;
    }

    var now = Utilities.formatDate(new Date(), Session.getScriptTimeZone(), 'yyyy-MM-dd HH:mm:ss');
    var next = last + 1;
    var inserted = 0;
    var updated = 0;
    var writes = {};                       // row number -> values
    rows.forEach(function (row) {
      var key = key_(row.sessionId, row.studentId);
      if (rowOf[key]) {
        updated++;
      } else {
        rowOf[key] = next++;
        inserted++;
      }
      writes[rowOf[key]] = toValues_(row, now);
    });

    writeRuns_(sheet, writes);
    SpreadsheetApp.flush();                // finish writing before the lock is released
    return reply_({ ok: true, inserted: inserted, updated: updated });
  } finally {
    lock.releaseLock();
  }
}

/** Writes neighbouring rows together. It never touches rows or columns that are not ours. */
function writeRuns_(sheet, writes) {
  var numbers = Object.keys(writes).map(Number).sort(function (a, b) { return a - b; });
  var needed = numbers[numbers.length - 1] - sheet.getMaxRows();
  if (needed > 0) sheet.insertRowsAfter(sheet.getMaxRows(), needed);

  var start = 0;
  for (var i = 1; i <= numbers.length; i++) {
    if (i < numbers.length && numbers[i] === numbers[i - 1] + 1) continue;
    var block = numbers.slice(start, i).map(function (n) { return writes[n]; });
    sheet.getRange(numbers[start], 1, block.length, COLUMNS.length)
      .setNumberFormat('@')                // plain text, so roll numbers are not changed to dates
      .setValues(block);
    start = i;
  }
}

function openTab_(book, requestedName) {
  var name = tabName_(requestedName);
  var headings = COLUMNS.map(function (c) { return c[1]; });
  var sheet = book.getSheetByName(name);
  if (!sheet) sheet = book.insertSheet(name);
  if (sheet.getLastRow() === 0) {
    sheet.getRange(1, 1, 1, headings.length).setValues([headings]).setFontWeight('bold');
    sheet.setFrozenRows(1);
    return sheet;
  }
  var current = sheet.getRange(1, 1, 1, headings.length).getValues()[0];
  return current.join('|') === headings.join('|') ? sheet : null;
}

function tabName_(name) {
  var clean = String(name || '').replace(/[\[\]*?\/\\:']/g, ' ').replace(/\s+/g, ' ').trim();
  return clean.substring(0, 90) || 'Attendance';
}

function toValues_(row, now) {
  return COLUMNS.map(function (c) {
    if (c[0] === 'syncedAt') return now;
    var value = row[c[0]];
    var text = value === null || value === undefined ? '' : String(value).substring(0, 500);
    // A name such as =IMPORTXML(...) must stay text and never run as a formula.
    return /^[=+\-@]/.test(text) ? "'" + text : text;
  });
}

function key_(sessionId, studentId) {
  return String(sessionId) + '|' + String(studentId);
}

function fail_(code, message) {
  return reply_({ ok: false, code: code, message: message });
}

function reply_(data) {
  return ContentService.createTextOutput(JSON.stringify(data))
    .setMimeType(ContentService.MimeType.JSON);
}