import { expect, test } from "@playwright/test";

test("a new user adds an item, deletes it and deletes the account", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const password = "correct horse battery";

  await page.goto("/signup");
  await page.getByLabel("Name").fill("Test");
  await page.getByLabel("Email").fill(`test-${Date.now()}@example.com`);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Create account" }).click();

  await page.getByLabel("Title").fill("Buy milk");
  await page.getByRole("button", { name: "Add item" }).click();
  await expect(page.getByRole("cell", { name: "Buy milk", exact: true })).toBeVisible();

  await page.getByRole("button", { name: "Delete Buy milk" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Delete" }).click();
  await expect(page.getByText("No items yet")).toBeVisible();

  // Leaves nothing behind.
  await page.goto("/account");
  await page.getByRole("button", { name: "Delete account" }).click();
  await page.getByRole("alertdialog").getByLabel("Password").fill(password);
  await page.getByRole("alertdialog").getByRole("button", { name: "Delete for good" }).click();
  await expect(page).toHaveURL("/");
  expect(errors).toEqual([]);
});
