// @vitest-environment node
import { readFileSync } from "node:fs";
import { expect, it, vi } from "vitest";
import { parseHTML } from "../src/services/html";
import { validatePackage } from "../src/services/packages";
import { validateResult } from "../src/services/runtime";

const origin = "https://www.69shuba.com";
const bookUrl = origin + "/book/123.htm";
const chapterUrl = origin + "/txt/123/501";
const { manifest, script } = validatePackage(JSON.parse(readFileSync("public/sources/shuba69.booksource", "utf8")));

function adapter(pages: Record<string, string>) {
  const request = vi.fn(async ({ url }: { url: string }) => {
    if (!(url in pages)) throw new Error("Unexpected request: " + url);
    return pages[url];
  });
  return { source: new Function("sdk", script + "\nreturn source;")({ request, parseHTML }), request };
}

it("keeps the packed booksource aligned with the source script", () => {
  expect(script).toBe(readFileSync("public/sources/shuba69.source.js", "utf8"));
});

it("loads a search result through book details, ordered chapters and clean readable paragraphs", async () => {
  const searchUrl = origin + "/modules/article/search.php";
  const { source, request } = adapter({
    [searchUrl]: '<ul class="newbox"><li><div class="newnav"><h3><a href="/book/123.htm">纸间测试小说</a></h3><div class="labelbox"><label>测试作者</label></div></div></li></ul>',
    [bookUrl]: '<meta property="og:novel:author" content="测试作者"><h1>纸间测试小说</h1><a href="/txt/123/502">最近一章</a>',
    [origin + "/book/123/"]: '<div id="catalog"><ul><li data-num="2"><a href="/txt/123/502">第二章</a></li><li data-num="1"><a href="/txt/123/501">第一章</a></li><li><a href="/txt/456/505">其他书籍</a></li></ul></div>',
    [chapterUrl]: '<div class="txtnav"><h1>第一章</h1><div id="txtright">广告</div>雨停了。<br><br>他推开窗。<div class="contentadv">推荐</div><script>ignored()</script></div>',
  });
  expect(manifest.domains).toEqual(["www.69shuba.com"]);
  const search = validateResult("search", await source.search("纸间测试")) as { items: unknown[] };
  expect(search.items).toHaveLength(1);
  expect(request).toHaveBeenCalledWith({ url: searchUrl, method: "POST", body: new URLSearchParams({ searchkey: "纸间测试", searchtype: "all" }).toString() });
  const book = validateResult("getBook", await source.getBook(search.items[0]));
  const chapters = validateResult("getChapters", await source.getChapters(book)) as { items: { id: string }[] };
  expect(chapters.items.map(item => item.id)).toEqual([chapterUrl, origin + "/txt/123/502"]);
  expect(validateResult("getChapter", await source.getChapter(chapters.items[0]))).toEqual({
    title: "第一章", paragraphs: ["雨停了。", "他推开窗。"],
  });
});

it("rejects a missing catalogue, empty chapter and external pagination", async () => {
  const { source, request } = adapter({
    [origin + "/book/123/"]: "<h1>当前页面不可用</h1>",
    [chapterUrl]: '<div class="txtnav"><h1>第一章</h1><div class="contentadv">广告</div></div>',
  });
  await expect(source.getChapters({ id: bookUrl })).rejects.toThrow("未返回完整目录");
  await expect(source.getChapter({ id: chapterUrl })).rejects.toThrow("正文为空");
  await expect(source.search("纸间", "https://another.example/modules/article/search.php")).rejects.toThrow("分页地址无效");
  expect(request).toHaveBeenCalledTimes(2);
});
