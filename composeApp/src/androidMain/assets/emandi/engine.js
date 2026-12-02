(function () {
  if (window.__emandi) return;
  var byName = function (name) {
    if (name && name.charAt(0) === '#') {
      var el = document.getElementById(name.substring(1));
      return el ? [el] : [];
    }
    return Array.prototype.slice.call(document.getElementsByName(name));
  };
  var fire = function (el) {
    ['input', 'change', 'blur'].forEach(function (type) {
      el.dispatchEvent(new Event(type, { bubbles: type !== 'blur' }));
    });
  };
  var options = function (name) {
    var el = byName(name)[0];
    if (!el || !el.options) return [];
    return Array.prototype.map.call(el.options, function (o) {
      return { value: o.value, label: (o.textContent || '').trim() };
    });
  };
  var has = function (target) {
    var els = byName(target.name);
    if (!els.length) return false;
    if (target.option === null || target.option === undefined) return true;
    if (els[0].type === 'radio') return els.some(function (e) { return e.value === target.option; });
    return options(target.name).some(function (o) { return o.value === target.option; });
  };
  var visible = function (el) {
    for (var node = el; node && node.nodeType === 1; node = node.parentElement) {
      var style = window.getComputedStyle(node);
      if (style.display === 'none' || style.visibility === 'hidden') return false;
    }
    return true;
  };
  var find = function (selector) {
    return Array.prototype.filter.call(document.querySelectorAll(selector), visible)[0] || null;
  };
  window.__emandi = {
    check: function (targets) {
      return targets.filter(function (t) { return !has(t); }).map(function (t) {
        return t.option === null || t.option === undefined ? t.name : t.name + '=' + t.option;
      });
    },
    loadedWithout: function (name) {
      return document.readyState === 'complete' && !byName(name).length;
    },
    set: function (name, value) {
      var els = byName(name);
      if (!els.length) return false;
      var el = els[0];
      if (el.type === 'radio') {
        var radio = els.filter(function (e) { return e.value === value; })[0];
        if (!radio) return false;
        if (!radio.checked) radio.click();
        return radio.checked;
      }
      if (el.options && !options(name).some(function (o) { return o.value === value; })) return false;
      el.value = value;
      fire(el);
      return true;
    },
    options: options,
    read: function (names) {
      var out = {};
      names.forEach(function (name) {
        var els = byName(name);
        if (!els.length) return;
        if (els[0].type === 'radio') {
          var checked = els.filter(function (e) { return e.checked; })[0];
          out[name] = checked ? checked.value : '';
        } else {
          out[name] = String(els[0].value);
        }
      });
      return out;
    },
    click: function (selector, forbidden) {
      var el = find(selector);
      if (!el || (forbidden && forbidden.some(function (f) {
        return f && (el.matches(f) || (el.closest && el.closest(f)));
      }))) return false;
      el.click();
      return true;
    },
    exists: function (selector) { return find(selector) !== null; },
    // innerText skips hidden text and scripts; textContent is the fallback for jsdom.
    text: function () { return document.body ? (document.body.innerText || document.body.textContent) : ''; },
    rows: function (selector) {
      return Array.prototype.map.call(document.querySelectorAll(selector), function (row) {
        return Array.prototype.map.call(row.cells || [], function (c) { return (c.textContent || '').trim(); });
      });
    },
    captcha: function (selector) {
      var img = document.querySelector(selector);
      if (!img || !img.complete || !img.naturalWidth) return null;
      var canvas = document.createElement('canvas');
      canvas.width = img.naturalWidth;
      canvas.height = img.naturalHeight;
      canvas.getContext('2d').drawImage(img, 0, 0);
      return canvas.toDataURL('image/png').split(',')[1];
    },
    style: function (css) {
      var meta = document.querySelector('meta[name=viewport]') || document.createElement('meta');
      meta.setAttribute('name', 'viewport');
      meta.setAttribute('content', 'width=device-width, initial-scale=1, maximum-scale=3');
      var style = document.createElement('style');
      style.textContent = css;
      document.head.appendChild(meta);
      document.head.appendChild(style);
      document.addEventListener('focus', function (e) {
        if (e.target.scrollIntoView) e.target.scrollIntoView({ block: 'center' });
      }, true);
      return true;
    }
  };
})();
