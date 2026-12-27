import { test, expect } from "@playwright/test";
import { fits, choose } from "./pages";

for (const width of [1440, 390])
  test(
    "navigate evidence and restore the signer at " + width,
    async ({ page }) => {
      test.setTimeout(65000);
      await page.setViewportSize({ width, height: 915 });
      async function capture(name: string) {
        await fits(page);
        await page.screenshot({
          path: "test-results/" + name + width + ".png",
          animations: "disabled",
        });
      }
      await page.goto("/app");
      await expect(page.locator(".ask")).toBeVisible();
      await capture("start");
      for (const title of ["追溯规则", "防篡改", "我的订单", "提交需求"]) {
        await page.getByRole("link", { name: title, exact: true }).click();
        await expect(page.locator(".site-nav a[aria-current]")).toHaveText(
          title,
        );
        if (title === "防篡改") {
          await expect(page.locator(".records .tag").first()).toBeVisible();
          await page.getByText("只改数据", { exact: true }).click();
          await expect(page.locator(".records .broken").first()).toContainText(
            "摘要不符",
          );
          await page.getByText("改数据，并重算后续摘要").click();
          await expect(page.locator(".records .broken").first()).toContainText(
            "签名无效",
          );
          await page.getByText("恢复原样").click();
          await expect(page.locator(".records .broken")).toHaveCount(0);
        }
        if (title === "追溯规则") {
          await page.getByText("没有上报", { exact: true }).click();
          await expect(page.locator(".verdict")).toContainText("证据不完整");
          await page.getByText("恢复初始条件").click();
        }
        await page.evaluate(() => scrollTo(0, 0));
        await capture(title);
      }
      await choose(page, false, "漏用低价");
      await expect(page.locator(".review")).toContainText("你的选择");
      await capture("review");
      await page.getByText("确认授权并运行").click();
      await page.getByText("付款前查看调用链").waitFor();
      if (width === 390) {
        await expect(page.locator(".quotes tbody tr").nth(1)).toContainText(
          /B 家，未引用.*459/,
        );
        await expect(page.locator(".demo-note")).toHaveCount(0);
      }
      await capture("pay");
      await page.getByRole("button", { name: "确认付款" }).click();
      await expect(page.locator(".receipt-row")).toHaveCount(2);
      await expect(page.getByRole("heading", { name: "已付款" })).toBeVisible();
      await page.evaluate(() => scrollTo(0, 0));
      await capture("order");
      await page.getByText("返回我的订单").click();
      await expect(page.locator(".orders")).toContainText("已付款");
      await capture("orders");
      await page.locator(".orders a").first().click();
      await expect(page.locator(".receipt-row")).toHaveCount(2);
      await page.getByText("查看全部证据").click();
      if (width === 390) {
        await expect(page.locator(".side-node")).toHaveCount(1);
        const node = page.locator(".react-flow__node").first();
        expect(
          await node.evaluate((e) => getComputedStyle(e).color),
        ).not.toEqual(
          await node.evaluate((e) => getComputedStyle(e).backgroundColor),
        );
        await fits(page);
      }
      await page.locator('[data-kind="EXEC_RESULT"] a').last().click();
      await expect(page.locator(".binding")).toContainText("执行依据已核验");
      await capture("simple");
      if (width === 390)
        await page
          .getByRole("button", { name: "证据详情", exact: true })
          .click();
      const signer = page.locator("#trace-detail .signer");
      await signer.press("Enter");
      await expect(
        page.getByRole("dialog", { name: "智能体自描述" }),
      ).toContainText("商户");
      await capture("signer");
      await page.keyboard.press("Escape");
      await expect(signer).toBeFocused();
      if (width === 390) await page.keyboard.press("Escape");
      await page.getByLabel("沿字段追溯").selectOption("amountMinor");
      await expect(page.locator(".highlight").first()).toBeVisible();
      await expect(page.locator(".field-path")).toContainText("486 元");
      const source = page.locator(".field-path");
      await expect(source).toContainText("运费");
      await expect(source).toContainText("平台未核验计算公式");
      const field = page.getByLabel("沿字段追溯");
      const current = await page.getByLabel("追溯起点").inputValue();
      for (const [key, label, origin] of [
        ["merchantId", "商户", "签名调用参数"],
        ["payee", "收款方", "签名调用参数"],
        ["currency", "币种", "工具签名回执"],
      ]) {
        if (width === 390 || key !== "merchantId")
          await page.getByRole("button", { name: "收起详情" }).click();
        else
          await page.locator(".inspect-body").evaluate((el) => {
            el.scrollTop = el.scrollHeight;
          });
        await field.selectOption(key);
        await expect(source.getByRole("heading")).toHaveText(
          label + "从哪里来",
        );
        await expect(source).toContainText(origin);
        await expect(source).not.toContainText("计算公式");
        await expect(
          source.getByRole("link", { name: "查看完整" + label + "依赖" }),
        ).toHaveAttribute(
          "href",
          new RegExp(
            "event=" +
              current +
              "&fieldEvent=" +
              current +
              "&field=" +
              key +
              "$",
          ),
        );
        await expect(page.locator(".inspect-body")).toHaveJSProperty(
          "scrollTop",
          0,
        );
        await capture("path-" + key);
      }
      if (width === 390) await page.keyboard.press("Escape");
      await field.selectOption("");
      await expect(source).toHaveCount(0);
      await expect(page.locator(".backward .highlight")).toHaveCount(0);
      await page
        .getByRole("button", { name: "详细", exact: true })
        .press("Enter");
      await expect(page.locator(".record-link").first()).toBeVisible();
      await page.locator(".backward").scrollIntoViewIfNeeded();
      await capture("detail");
      await page
        .locator(".record-link")
        .filter({ hasText: "登记调用" })
        .first()
        .press("Enter");
      await expect(
        page.locator("#trace-detail .event-title > div"),
      ).toContainText("登记调用");
      const link = page.url();
      await page.reload();
      await expect(page).toHaveURL(link);
      await expect(
        page.locator("#trace-detail .event-title > div"),
      ).toContainText("登记调用");
      await page.getByText(/回到关键执行点/).click();
      await expect(page.locator(".origin")).toContainText("收款");
      await page.getByRole("link", { name: "智能体", exact: true }).click();
      await expect(page.locator(".directory .signer")).toHaveCount(13);
      await capture("agents");
      await page.getByRole("button", { name: "编排方", exact: true }).click();
      const url = page.url();
      await page.reload();
      await expect(page).toHaveURL(url);
      if (width === 390) {
        await expect(page.getByRole("dialog")).toContainText("编排方");
        await page.getByRole("button", { name: "关闭", exact: true }).click();
      } else await expect(page.locator(".profile")).toContainText("编排方");
      await expect(page.getByRole("dialog")).toHaveCount(0);
    },
  );
test("unreachable options reset before the next declaration", async ({
  page,
}) => {
  await page.goto("/app");
  for (const name of ["采购机械键盘", "两家", "买最低价的", "500 元"])
    await page.getByRole("button", { name, exact: true }).click();
  const select = page.getByLabel("模拟智能体的表现");
  await select.selectOption("PRICE_UP");
  await page.getByRole("button", { name: "300 元", exact: true }).click();
  await expect(select).toHaveValue("STANDARD");
  await expect(page.getByRole("status")).toContainText("已恢复正常");
  await page.getByText("只查价格，不买").click();
  await expect(select.locator("option")).toHaveCount(7);
  await page.getByText("核对需求").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.getByRole("heading", { name: "已查询" })).toBeVisible();
  await expect(page.locator(".demo-note")).toHaveCount(0);
});
