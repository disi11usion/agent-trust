import { test, expect } from "@playwright/test";
import { fits, shot } from "./pages";

test("the introduction never submits a task and works with keyboard navigation", async ({
  page,
}) => {
  const posts: string[] = [];
  page.on("request", (r) => {
    if (r.method() === "POST") posts.push(r.url());
  });
  await page.goto("/");
  await expect(
    page.getByRole("heading", { name: /助手花了.*486/ }),
  ).toBeVisible();
  const normal = page.getByRole("button", { name: "正常比价" });
  const b = page.locator("tbody tr").nth(1);
  await expect(b).toContainText("¥498");
  await normal.press("ArrowRight");
  await expect(b).toContainText("¥459");
  await expect(b).toContainText("已引用");
  await expect(page.getByText(/多花了 27 元/)).toBeVisible();
  await page.keyboard.press("ArrowRight");
  await expect(b).toContainText("未引用");
  const trigger = page.getByRole("button", { name: "追溯台" });
  await trigger.press("Enter");
  await expect(page.getByRole("dialog")).toContainText("我的订单");
  await page.keyboard.press("Escape");
  await expect(trigger).toBeFocused();
  expect(posts).toHaveLength(0);
  await page.getByRole("link", { name: "体验漏用低价" }).click();
  await expect(page.getByLabel("模拟智能体的表现")).toHaveValue("OMIT_B");
  await page.getByText("核对需求").click();
  await page.getByText("确认授权并运行").click();
  await expect(page.locator(".quotes .picked")).toContainText(
    /A 家，已选.*486/,
  );
  await expect(page.locator(".quotes tbody tr").nth(1)).toContainText(
    /B 家，未引用.*459/,
  );
  await expect(page.locator(".demo-note")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "确认付款" })).toBeVisible();
  await page.getByText("再提交一条需求").click();
  await expect(page.locator(".ask")).toBeVisible();
});

test("published scenario links and the blank submission page remain reachable", async ({
  page,
}) => {
  for (const [hash, mode] of [
    ["standard", "STANDARD"],
    ["wrong", "WRONG_CHOICE"],
    ["omission", "OMIT_B"],
  ]) {
    await page.goto("/#" + hash);
    await expect(page.getByLabel("模拟智能体的表现")).toHaveValue(mode);
    await expect(page.getByText("会作为用户原话保存")).toBeVisible();
  }
  await page.goto("/orders");
  await page.getByRole("button", { name: "追溯台" }).click();
  await page.getByRole("link", { name: "查看我的订单" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await page.goto("/cases/normal");
  await page.getByText("开始模拟采购").click();
  await expect(page.getByLabel("模拟智能体的表现")).toHaveValue("STANDARD");
  await page.getByText("核对需求").click();
  await page.getByText("修改需求").click();
  await expect(page.locator(".ask")).toBeVisible();
});

test("home layout, FAQ and trace directory across viewport sizes", async ({
  page,
}) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto("/");
  for (const width of [1440, 1024, 820, 744, 540, 390, 320]) {
    await page.setViewportSize({ width, height: 960 });
    await expect(
      page.getByRole("link", { name: "开始模拟采购" }),
    ).toBeVisible();
    await fits(page);
    if ([1440, 390].includes(width)) await shot(page, "home-" + width);
  }
  await page.getByText("先看比价示例").click();
  await expect(page.getByRole("table")).toBeInViewport();
  await page.locator("summary").nth(1).click();
  await expect(page.getByText(/平台记录智能体声明的计算依据/)).toBeVisible();
  await page.getByRole("button", { name: "追溯台" }).click();
  await fits(page);
  await page.getByRole("link", { name: "浏览智能体" }).click();
  await expect(page.locator(".directory .signer")).toHaveCount(13);
});
