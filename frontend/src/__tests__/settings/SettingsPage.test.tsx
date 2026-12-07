import { beforeEach, describe, it, expect, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";

const { navigateMock } = vi.hoisted(() => ({ navigateMock: vi.fn() }));
vi.mock("react-router-dom", async (importOriginal) => {
  const actual = await importOriginal<typeof import("react-router-dom")>();
  return { ...actual, useNavigate: () => navigateMock };
});
vi.mock("../../header/AppHeader", () => ({ AppHeader: () => null }));
vi.mock("../../dashboard/DashboardBackground", () => ({
  DashboardBackground: () => null,
}));
vi.mock("../../settings/useScrollSpy", () => ({ useScrollSpy: () => "" }));
// Sections pull in providers/data we don't need to exercise the back link.
vi.mock("../../settings/sections/AccountSection", () => ({
  AccountSection: () => null,
}));
vi.mock("../../settings/sections/SecuritySection", () => ({
  SecuritySection: () => null,
}));
vi.mock("../../settings/sections/TokensSection", () => ({
  TokensSection: () => null,
}));
vi.mock("../../settings/sections/NotificationsSection", () => ({
  NotificationsSection: () => null,
}));
vi.mock("../../settings/sections/AppearanceSection", () => ({
  AppearanceSection: () => null,
}));
vi.mock("../../settings/sections/AboutSection", () => ({
  AboutSection: () => null,
}));
vi.mock("../../settings/sections/DeleteAccountSection", () => ({
  DeleteAccountSection: () => null,
}));

import SettingsPage from "../../settings/SettingsPage";

beforeEach(() => navigateMock.mockReset());

describe("SettingsPage", () => {
  it("'Back to dashboard' navigates to '/' so RootRedirect picks the role's home", async () => {
    render(
      <MemoryRouter>
        <SettingsPage />
      </MemoryRouter>,
    );
    await userEvent.click(
      screen.getByRole("button", { name: /back to dashboard/i }),
    );
    expect(navigateMock).toHaveBeenCalledWith("/");
  });
});
