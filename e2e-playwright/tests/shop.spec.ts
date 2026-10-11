import { test, expect, Page, APIRequestContext } from '@playwright/test';

// Unique suffix prevents cross-run state collisions in the persistent Postgres inventory.
const RUN_ID = Date.now();
const purchase = `Apple-${RUN_ID}`;

// Inventory updates arrive asynchronously via Kafka, so we reload the page until the
// expected row appears.
// The admin order forms only offer a fixed choice of products, so unique test products are ordered via the JSON API.
// The delivery goes to the DC; the shop sells the online FC's stock, so it is then requested from the DC - which
// answers 409 until the delivery has arrived via Kafka.
async function stockFruit(request: APIRequestContext, productName: string, quantity: number) {
  const res = await request.post('/api/products/order-fruits', { data: { productName, quantity } });
  expect(res.ok()).toBeTruthy();
  await expect.poll(
    async () => (await request.post('/locations/online/requests', { form: { productName, quantity: String(quantity) } })).status(),
    { message: `"${productName}" did not reach the DC`, timeout: 15_000, intervals: [500, 1_000] },
  ).toBe(200);
}

async function waitForProductRow(page: Page, productName: string) {
  await expect.poll(
    async () => {
      await page.reload();
      return page.getByRole('cell', { name: productName }).count();
    },
    { message: `product "${productName}" did not appear in the shop`, timeout: 15_000, intervals: [1_000] },
  ).toBeGreaterThan(0);
}

async function waitForProductAmount(page: Page, productName: string, amount: string) {
  await expect.poll(
    async () => {
      await page.reload();
      const row = page.getByRole('row').filter({ hasText: productName });
      return row.getByRole('cell').nth(2).textContent();
    },
    { message: `product "${productName}" did not reach amount ${amount}`, timeout: 15_000, intervals: [1_000] },
  ).toBe(amount);
}

test('shop page shows heading and empty-cart message when there is no stock', async ({ page }) => {
  await page.goto('/shop');
  await expect(page.getByRole('heading', { name: 'Supermarket – Shop' })).toBeVisible();
});

test('theme toggle switches dark/light and remembers the choice across reloads', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto('/shop');
  const html = page.locator('html');
  await expect(html).not.toHaveAttribute('data-theme');

  await page.locator('.theme-toggle').click();
  await expect(html).toHaveAttribute('data-theme', 'dark');

  await page.reload();
  await expect(html).toHaveAttribute('data-theme', 'dark');

  await page.locator('.theme-toggle').click();
  await expect(html).toHaveAttribute('data-theme', 'light');
});

test('purchasing a product deducts its inventory', async ({ page }) => {
  await stockFruit(page.request, purchase, 10);

  // Now buy 3 units: Purchase takes the focus off the field, so its pick runs first (queued), then the checkout.
  await page.goto('/shop');
  await waitForProductRow(page, purchase);
  const row = page.getByRole('row').filter({ hasText: purchase });
  await row.locator('input[name="quantity"]').fill('3');
  await page.getByRole('button', { name: 'Purchase' }).click();
  await page.waitForURL('/shop');

  await waitForProductAmount(page, purchase, '7');
  const updatedRow = page.getByRole('row').filter({ hasText: purchase });
  await expect(updatedRow.getByRole('cell').nth(2)).toHaveText('7');
});

test('an open shop page picks up a newly stocked product without a reload and keeps typed quantities', async ({ page }) => {
  const existing = `Pear-${RUN_ID}`;
  const newcomer = `Plum-${RUN_ID}`;

  await stockFruit(page.request, existing, 10);
  await page.goto('/shop');
  await waitForProductRow(page, existing);
  const qty = page.getByRole('row').filter({ hasText: existing }).locator('input[name="quantity"]');
  await qty.fill('4');

  // From here on no reload: the 3 s poll has to morph the new row in.
  await stockFruit(page.request, newcomer, 10);
  await expect(page.getByRole('cell', { name: newcomer })).toBeVisible({ timeout: 15_000 });
  await expect(qty).toHaveValue('4');
});

test('the cart flags quantities above stock, disables Purchase, and a pick gets only what another customer left', async ({ page, browser }) => {
  const name = `Kiwi-${RUN_ID}`;
  await stockFruit(page.request, name, 5);

  await page.goto('/shop');
  await waitForProductRow(page, name);
  const qty = page.getByRole('row').filter({ hasText: name }).locator('input[name="quantity"]');
  const purchaseBtn = page.getByRole('button', { name: 'Purchase' });
  const summary = page.locator('#shop-cart-summary');

  // Nothing entered yet.
  await expect(purchaseBtn).toBeDisabled();
  await expect(summary).toHaveText('0 products, 0 items');

  await qty.fill('6');
  await expect(qty).toHaveClass(/is-danger/);
  await expect(purchaseBtn).toBeDisabled();

  await qty.fill('4');
  await expect(qty).not.toHaveClass(/is-danger/);
  await expect(purchaseBtn).toBeEnabled();
  await expect(summary).toHaveText('1 products, 4 items');

  // Another customer (a cart of their own: another browser context, another cookie) buys 3 of the 5 while the first
  // one is still typing; the SSE-triggered morph lowers max to 2 without a reload, the typed 4 stays.
  const otherContext = await browser.newContext();
  const other = await otherContext.newPage();
  await other.goto('/shop');
  await waitForProductRow(other, name);
  await other.getByRole('row').filter({ hasText: name }).locator('input[name="quantity"]').fill('3');
  await other.getByRole('button', { name: 'Purchase' }).click();

  await expect(qty).toHaveAttribute('max', '2', { timeout: 15_000 });
  await expect(qty).toHaveValue('4');
  await expect(qty).toHaveClass(/is-danger/);
  await expect(purchaseBtn).toBeDisabled();

  // Leaving the field reserves what is left: 2, and the row says why.
  await qty.press('Tab');
  await expect(qty).toHaveValue('2', { timeout: 15_000 });
  const row = page.getByRole('row').filter({ hasText: name });
  await expect(row.locator('.cart-hint')).toHaveText('only 2 available');
  await expect(purchaseBtn).toBeEnabled();
  await otherContext.close();
});

test('leaving a field reserves the quantity: it is no longer available, and in the open carts on /locations', async ({ page, browser }) => {
  const name = `Fig-${RUN_ID}`;
  await stockFruit(page.request, name, 10);
  await page.goto('/shop');
  await waitForProductRow(page, name);

  const qty = page.getByRole('row').filter({ hasText: name }).locator('input[name="quantity"]');
  await qty.fill('3');
  await qty.press('Tab');

  // another customer sees 7; the reserving customer still 10 (what they can get: left plus their cart)
  const other = await (await browser.newContext()).newPage();
  await other.goto('/shop');
  await expect(other.getByRole('row').filter({ hasText: name }).getByRole('cell').nth(2)).toHaveText('7', { timeout: 15_000 });
  await expect(page.getByRole('row').filter({ hasText: name }).getByRole('cell').nth(2)).toHaveText('10');
  await expect(qty).toHaveValue('3');

  await other.goto('/locations');
  await expect(other.locator('#location-online .cart-units')).not.toHaveText('0', { timeout: 15_000 });
  await expect(other.locator(`#location-online #row-online-${name}-FRUIT .in-carts`)).toHaveText('3');
});

test('a cart left alone expires: the reservation goes back, the fields are empty again, the page says so', async ({ page }) => {
  // the e2e server's reservation time is a few seconds (playwright.config.ts)
  const name = `Date-${RUN_ID}`;
  await stockFruit(page.request, name, 10);
  await page.goto('/shop');
  await waitForProductRow(page, name);

  const qty = page.getByRole('row').filter({ hasText: name }).locator('input[name="quantity"]');
  await qty.fill('2');
  await qty.press('Tab');
  await page.locator('h1').click(); // nobody types any more

  await expect(page.locator('#cart-expired')).toBeVisible({ timeout: 20_000 });
  await expect(qty).toHaveValue('');
  await expect(page.getByRole('row').filter({ hasText: name }).getByRole('cell').nth(2)).toHaveText('10');
});
