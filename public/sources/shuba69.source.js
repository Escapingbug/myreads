const BASE = 'https://www.69shuba.com';
const SEARCH = '/modules/article/search.php';
const BOOK = /^\/book\/(\d{1,12})\.htm$/;
const CHAPTER = /^\/txt\/(\d{1,12})\/\d{1,16}$/;
const text = node => node?.textContent?.trim() || '';
const meta = (doc, key) => doc.querySelector(`meta[property="${key}"]`)?.getAttribute('content')?.trim() || '';
function siteURL(value, pattern) {
  if (!value) return;
  const url = new URL(value, BASE);
  if (url.origin === BASE && !url.username && !url.password && pattern.test(url.pathname)) return url;
}
function bookURL(ref) {
  const url = siteURL(ref.url || ref.id, BOOK);
  if (!url) throw Error('69 书吧的书籍地址无效');
  return BASE + url.pathname;
}
const page = async options => sdk.parseHTML(await sdk.request(options));

const source = {
  async search(keyword, cursor) {
    const searchURL = cursor ? siteURL(cursor, /^\/modules\/article\/search\.php$/) : null;
    if (cursor && !searchURL) throw Error('69 书吧的搜索分页地址无效');
    const doc = await page(searchURL ? { url: searchURL.href } : {
      url: BASE + SEARCH, method: 'POST', body: new URLSearchParams({ searchkey: keyword, searchtype: 'all' }).toString(),
    });
    const books = new Map();
    for (const heading of doc.querySelectorAll('.newbox h3 a[href]')) {
      const url = siteURL(heading.getAttribute('href'), BOOK);
      const title = text(heading);
      if (!url || !title || books.has(url.pathname)) continue;
      const card = heading.closest('li') || heading.closest('.bookbox') || heading.parentElement?.parentElement;
      const author = text(card?.querySelector('.author, .bookinfo label, .labelbox label, label')).replace(/^作者\s*[:：]\s*/, '');
      const id = BASE + url.pathname;
      books.set(url.pathname, { id, url: id, title, author, description: text(card?.querySelector('.intro, .desc, .newnav > p')) });
    }
    if (!books.size && !/没有找到|未找到|无相关|没有搜索到|暂无结果|共有\s*0\s*条/.test(text(doc.body)))
      throw Error('69 书吧未返回搜索结果页面，请稍后重试');
    const next = [...doc.querySelectorAll('a[href]')].find(link => /^(下一页|下页|下一頁)$/.test(text(link)));
    return { items: [...books.values()], nextCursor: siteURL(next?.getAttribute('href'), /^\/modules\/article\/search\.php$/)?.href };
  },
  async getBook(ref) {
    const url = bookURL(ref);
    const doc = await page({ url });
    const title = meta(doc, 'og:novel:book_name') || meta(doc, 'og:title') || text(doc.querySelector('h1'));
    if (!title || !doc.querySelector('a[href^="/txt/"], a[href*="/txt/"], #catalog'))
      throw Error('69 书吧的书籍页面不可用');
    const author = meta(doc, 'og:novel:author') || text([...doc.querySelectorAll('p')].find(p => /^作者\s*[:：]/.test(text(p)))).replace(/^作者\s*[:：]\s*/, '');
    return {
      id: url, url, title, author: author || ref.author || '',
      description: meta(doc, 'og:description') || text(doc.querySelector('.navtxt')),
      category: meta(doc, 'og:novel:category'), status: meta(doc, 'og:novel:status'),
    };
  },
  async getChapters(ref, cursor) {
    const book = bookURL(ref).match(/\/(\d+)\.htm$/)[1];
    const path = new RegExp(`^/book/${book}/$`);
    const url = cursor ? siteURL(cursor, path) : new URL(`/book/${book}/`, BASE);
    if (!url) throw Error('69 书吧的目录分页地址无效');
    const doc = await page({ url: url.href });
    const list = doc.querySelector('#catalog');
    if (!list) throw Error('69 书吧未返回完整目录');
    const items = new Map();
    for (const link of list.querySelectorAll('li a[href]')) {
      const chapter = siteURL(link.getAttribute('href'), CHAPTER);
      const title = text(link);
      if (!chapter || chapter.pathname.match(CHAPTER)[1] !== book || !title) continue;
      const id = BASE + chapter.pathname;
      if (!items.has(id)) {
        const number = link.closest('li')?.getAttribute('data-num');
        items.set(id, { chapter: { id, url: id, title }, number: /^\d+$/.test(number || '') ? Number(number) : null });
      }
    }
    if (!items.size) throw Error('69 书吧未返回可读章节');
    const next = [...doc.querySelectorAll('a[href]')].find(link => /^(下一页|下页|下一頁)$/.test(text(link)));
    const entries = [...items.values()];
    if (entries.every(item => item.number !== null)) entries.sort((a, b) => a.number - b.number);
    return { items: entries.map(item => item.chapter), nextCursor: siteURL(next?.getAttribute('href'), path)?.href };
  },
  async getChapter(ref) {
    const url = siteURL(ref.url || ref.id, CHAPTER);
    if (!url) throw Error('69 书吧的章节地址无效');
    const doc = await page({ url: BASE + url.pathname });
    const content = doc.querySelector('.txtnav');
    if (!content) throw Error('69 书吧未返回正文');
    const title = text(content.querySelector('h1')) || ref.title;
    content.querySelectorAll('h1, script, style, iframe, noscript, ins, form, .txtinfo, .txt-info, .hide, [hidden], .bottem1, .bottom-ad, .contentadv, #txtright').forEach(el => el.remove());
    const parts = [];
    const visit = node => {
      if (node.nodeType === 3) parts.push(node.textContent);
      else if (node.nodeType === 1) {
        const block = /^(BR|P|DIV|SECTION|HR)$/.test(node.tagName);
        if (block) parts.push('\n');
        node.childNodes.forEach(visit);
        if (block) parts.push('\n');
      }
    };
    visit(content);
    const paragraphs = parts.join('').split(/\r?\n/).map(line => line.trim())
      .filter(line => line && !/^[（(]本章完[）)]$/.test(line));
    if (!paragraphs.length) throw Error('69 书吧章节正文为空');
    return { title, paragraphs };
  }
};
