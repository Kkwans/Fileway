import { CrepeBuilder } from "@milkdown/crepe/builder";
import { codeMirror } from "@milkdown/crepe/feature/code-mirror";
import { cursor } from "@milkdown/crepe/feature/cursor";
import { listItem } from "@milkdown/crepe/feature/list-item";
import { table } from "@milkdown/crepe/feature/table";
import { toolbar } from "@milkdown/crepe/feature/toolbar";
import { commandsCtx, editorViewCtx } from "@milkdown/kit/core";
import { TextSelection } from "@milkdown/kit/prose/state";
import { toggleStrongCommand, toggleEmphasisCommand, wrapInOrderedListCommand, wrapInBulletListCommand } from "@milkdown/kit/preset/commonmark";
import remarkGfm from "remark-gfm";
import remarkParse from "remark-parse";
import { unified } from "unified";
import "@milkdown/crepe/theme/common/prosemirror.css";
import "@milkdown/crepe/theme/common/reset.css";
import "@milkdown/crepe/theme/common/code-mirror.css";
import "@milkdown/crepe/theme/common/cursor.css";
import "@milkdown/crepe/theme/common/list-item.css";
import "@milkdown/crepe/theme/common/toolbar.css";
import "@milkdown/crepe/theme/common/table.css";
import "@milkdown/crepe/theme/frame.css";
import "./editor.css";

const channel = window.chrome.webview;
let current = null;
let queue = Promise.resolve();
const markdownSyntax = unified().use(remarkParse).use(remarkGfm);

const ui = {
  "zh-CN": {
    editorName: "Markdown 正文",
    toolbar: { boldLabel: "加粗", italicLabel: "斜体", strikethroughLabel: "删除线", codeLabel: "行内代码", linkLabel: "链接" },
    code: { searchPlaceholder: "搜索代码语言", copyText: "复制代码", noResultText: "未找到匹配语言",
      previewLabel: "预览", previewLoading: "正在加载预览…", previewToggleText: editing => editing ? "编辑代码" : "隐藏代码" },
    plainText: "纯文本", languageLabel: "代码语言",
  },
  "en-US": {
    editorName: "Markdown document",
    toolbar: {},
    code: {},
    plainText: "Text", languageLabel: "Code language",
  },
};

// The pinned code-block renderer hardcodes the unlabelled text fallback. Use
// the editor model to distinguish it from an explicit language ID of "Text".
// Only annotate code-block UI, never the markdown content or code itself.
function attachCodeControlLabels(view, labels) {
  const blocks = new Set();
  let queued = false;
  let stopped = false;
  const root = view.dom;
  function mark(element, descendants = false) {
    if (!(element instanceof Element)) return;
    const owner = element.closest(".milkdown-code-block");
    if (owner && root.contains(owner)) blocks.add(owner);
    if (descendants) for (const block of element.querySelectorAll(".milkdown-code-block")) blocks.add(block);
  }
  function update(block) {
    if (!root.contains(block)) return;
    const trigger = block.querySelector(".tools .language-button");
    if (!trigger) return;
    const pos = view.posAtDOM(block, 0);
    const node = view.state.doc.nodeAt(pos);
    const resolved = view.state.doc.resolve(pos);
    const code = node?.type.name === "code_block" ? node : resolved.parent.type.name === "code_block" ? resolved.parent : null;
    if (code && !code.attrs.language && trigger.firstChild?.nodeType === Node.TEXT_NODE &&
        trigger.firstChild.textContent === "Text" && labels.plainText !== "Text") {
      trigger.firstChild.textContent = labels.plainText;
    }
    const language = code ? code.attrs.language || labels.plainText : trigger.textContent.trim();
    trigger.setAttribute("aria-label", language ? labels.languageLabel + ": " + language : labels.languageLabel);
    trigger.setAttribute("aria-expanded", trigger.dataset.expanded === "true" ? "true" : "false");
    const search = block.querySelector(".language-picker .search-input");
    if (search) search.setAttribute("aria-label", search.placeholder);
    const list = block.querySelector(".language-picker .language-list");
    if (list) list.setAttribute("aria-label", labels.languageLabel);
  }
  function flush() {
    queued = false;
    if (stopped) return;
    for (const block of blocks) update(block);
    blocks.clear();
  }
  mark(root, true);
  flush();
  const observer = new MutationObserver(records => {
    for (const record of records) {
      mark(record.target instanceof Element ? record.target : record.target.parentElement);
      for (const element of record.addedNodes) mark(element, true);
    }
    if (blocks.size && !queued) {
      queued = true;
      queueMicrotask(flush);
    }
  });
  observer.observe(root, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ["data-expanded"] });
  return () => {
    stopped = true;
    observer.disconnect();
    blocks.clear();
  };
}

const formatActions = new Map([
  ["bold", toggleStrongCommand],
  ["italic", toggleEmphasisCommand],
  ["ordered", wrapInOrderedListCommand],
  ["bullet", wrapInBulletListCommand],
]);

const maximumOutlineHeadings = 256;
const maximumOutlineTitle = 256;

function prepareOutline(element) {
  const headings = [];
  let truncated = false;
  for (const node of element.children) {
    if (!/^H[1-6]$/.test(node.tagName)) continue;
    if (headings.length === maximumOutlineHeadings) { truncated = true; break; }
    const clipped = node.textContent.trim().slice(0, maximumOutlineTitle).replace(/[\ud800-\udbff]$/, "");
    headings.push({ node, level: Number(node.tagName[1]), title: clipped });
  }
  return { headings, truncated };
}

function fingerprint(tree) {
  return JSON.stringify(tree, (key, value) => {
    if (key === "position") return undefined;
    if (value?.type === "text") {
      return { ...value, value: value.value.replace(/[ \t]*\r?\n[ \t]*/g, " ") };
    }
    return value;
  });
}

function hasRawHtml(node) {
  return node.type === "html" || node.children?.some(hasRawHtml) === true;
}

function uniqueBlocks(tree) {
  const blocks = new Map();
  for (const node of tree.children) {
    const key = fingerprint(node);
    blocks.set(key, blocks.has(key) ? null : node.position);
  }
  return blocks;
}

function snapshot(state) {
  const markdown = state.editor.getMarkdown();
  if (markdown === state.canonical) return state.original;
  const tree = markdownSyntax.parse(markdown);
  const editedBlocks = uniqueBlocks(tree);
  const parts = [];
  let offset = 0;
  for (const [key, range] of editedBlocks) {
    const original = state.blocks.get(key);
    if (!range || !original) continue;
    parts.push(markdown.slice(offset, range.start.offset));
    parts.push(state.original.slice(original.start.offset, original.end.offset));
    offset = range.end.offset;
  }
  if (parts.length === 0) return markdown;
  parts.push(markdown.slice(offset));
  const preserved = parts.join("");
  return fingerprint(tree) === fingerprint(markdownSyntax.parse(preserved)) ? preserved : markdown;
}

async function openDocument(message) {
  if (current) {
    current.removeFormatSelection?.();
    current.removeCodeControlLabels?.();
    await current.editor.destroy();
  }
  const locale = message.locale === "en-US" ? "en-US" : "zh-CN";
  const labels = ui[locale];
  document.documentElement.lang = locale;
  current = null;
  const sourceTree = markdownSyntax.parse(message.text);
  const frontMatter = /^---\s*\r?\n[\w-]+\s*:/.test(message.text);
  if (frontMatter || hasRawHtml(sourceTree)) {
    channel.postMessage({ kind: "unsupported", id: message.id });
    return;
  }
  const editor = new CrepeBuilder({
    root: "#document",
    defaultValue: message.text,
  }).addFeature(cursor).addFeature(listItem).addFeature(table)
    .addFeature(codeMirror, labels.code).addFeature(toolbar, labels.toolbar);
  const documentState = { editor, id: message.id, original: message.text, canonical: null, blocks: uniqueBlocks(sourceTree) };
  editor.on((listener) => {
    listener.markdownUpdated((_ctx, markdown) => {
      if (current === documentState && documentState.canonical !== null && !editor.readonly) {
        channel.postMessage({ kind: "dirty", id: documentState.id,
          text: markdown === documentState.canonical ? documentState.original : markdown });
      }
    });
  });
  editor.setReadonly(true);
  await editor.create();
  documentState.canonical = editor.getMarkdown();
  if (fingerprint(sourceTree) !== fingerprint(markdownSyntax.parse(documentState.canonical))) {
    await editor.destroy();
    channel.postMessage({ kind: "unsupported", id: message.id });
    return;
  }
  current = documentState;
  editor.editor.action((ctx) => {
    const view = ctx.get(editorViewCtx);
    const element = view.dom;
    element.setAttribute("role", "textbox");
    element.setAttribute("aria-label", labels.editorName);
    documentState.removeCodeControlLabels = attachCodeControlLabels(view, labels);
    documentState.outline = prepareOutline(element);
    const rememberRange = () => {
      if (current !== documentState || editor.readonly || document.activeElement !== element) return;
      const range = window.getSelection();
      if (!range?.anchorNode || !range.focusNode ||
          !element.contains(range.anchorNode) || !element.contains(range.focusNode)) return;
      try {
        documentState.formatSelection = {
          anchor: view.posAtDOM(range.anchorNode, range.anchorOffset),
          head: view.posAtDOM(range.focusNode, range.focusOffset),
          document: view.state.doc,
        };
      } catch {
        documentState.formatSelection = null;
      }
    };
    document.addEventListener("selectionchange", rememberRange);
    element.addEventListener("blur", rememberRange, true);
    documentState.removeFormatSelection = () => {
      document.removeEventListener("selectionchange", rememberRange);
      element.removeEventListener("blur", rememberRange, true);
    };
    element.setAttribute("aria-multiline", "true");
    element.setAttribute("aria-readonly", "true");
  });
  channel.postMessage({ kind: "loaded", id: message.id });
  const { headings, truncated } = documentState.outline;
  channel.postMessage({ kind: "outline", id: message.id, truncated,
    items: headings.map(({ level, title }) => ({ level, title })) });
}

async function receive(message) {
  if (message.kind === "theme") {
    document.documentElement.dataset.dark = String(message.dark);
    return;
  }
  if (message.kind === "load") {
    await openDocument(message);
    return;
  }
  if (!current || message.id !== current.id) return;
  if (message.kind === "format") {
    if (!Number.isInteger(message.request)) return;
    // Milkdown initializes each command key when it mounts the plugin.
    // Resolve it only after this editor has loaded, not during module import.
    const command = formatActions.get(message.action)?.key;
    let applied = false;
    if (command && !current.editor.readonly) current.editor.editor.action((ctx) => {
      const view = ctx.get(editorViewCtx);
      if (!view.editable) return;
      // A native toolbar takes HWND focus, which can leave ProseMirror's
      // most recent DOM selection uncommitted when the browser blurs.
      // Capture its live selection before blur, then map back into this same
      // document with a non-editing transaction. Never modify the DOM here.
      const previous = current.formatSelection;
      view.focus();
      if (previous && previous.document === view.state.doc &&
          previous.anchor <= view.state.doc.content.size && previous.head <= view.state.doc.content.size) {
        const selection = TextSelection.between(view.state.doc.resolve(previous.anchor), view.state.doc.resolve(previous.head));
        if (!selection.eq(view.state.selection)) view.dispatch(view.state.tr.setSelection(selection));
      }
      applied = ctx.get(commandsCtx).call(command);
    });
    channel.postMessage({ kind: "formatResult", id: current.id, request: message.request, applied });
    return;
  }
  if (message.kind === "outlineJump") {
    if (!current.editor.readonly || !Number.isInteger(message.index)) return;
    const entry = current.outline.headings[message.index];
    if (entry?.node.isConnected) entry.node.scrollIntoView({ block: "start", behavior: "instant" });
    return;
  }
  if (message.kind === "editable") {
    current.editor.setReadonly(!message.value);
    current.formatSelection = null;
    current.editor.editor.action((ctx) => ctx.get(editorViewCtx).dom.setAttribute("aria-readonly", String(!message.value)));
  }
  if (message.kind === "focus") current.editor.editor.action((ctx) => ctx.get(editorViewCtx).focus());
  if (message.kind === "snapshot") {
    channel.postMessage({
      kind: "snapshot", id: current.id, request: message.request,
      text: snapshot(current),
    });
  }
}

channel.addEventListener("message", ({ data }) => {
  queue = queue.then(() => receive(data)).catch(() => channel.postMessage({ kind: "failed", id: data.id }));
});

document.addEventListener("click", (event) => {
  const link = event.target instanceof Element ? event.target.closest("a") : null;
  if (!link) return;
  event.preventDefault();
  const url = link.getAttribute("href");
  if (current && (current.editor.readonly || event.ctrlKey) && /^https?:\/\//i.test(url ?? "")) {
    channel.postMessage({ kind: "link", id: current.id, url });
  }
}, true);

document.addEventListener("keydown", (event) => {
  if (event.isComposing) return;
  const key = event.key.toLowerCase();
  const openCodePicker = key === "escape" && document.querySelector(
    "#document .milkdown-code-block .language-button[data-expanded='true']"
  );
  if (openCodePicker) {
    event.preventDefault();
    event.stopPropagation();
    openCodePicker.click();
    openCodePicker.focus();
    return;
  }
  const kind = key === "escape" ? "close" : event.ctrlKey && key === "f" ? "find" : event.ctrlKey && key === "s" ? "save" : null;
  if (!kind) return;
  event.preventDefault();
  if (kind === "find") event.stopPropagation();
  channel.postMessage({ kind });
}, true);

channel.postMessage({ kind: "ready" });
