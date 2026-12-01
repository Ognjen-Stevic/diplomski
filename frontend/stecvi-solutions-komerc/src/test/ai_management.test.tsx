import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { beforeEach, expect, it, vi } from "vitest";

const state = vi.hoisted(() => ({
  user: { role: "CEO" },
  permission: true,
  status: vi.fn(),
  jobs: vi.fn(),
  audit: vi.fn(),
  job: vi.fn(),
  acknowledge: vi.fn(),
  models: vi.fn(),
  model: vi.fn(),
  activations: vi.fn(),
  datasets: vi.fn(),
  compareModels: vi.fn(),
  startTraining: vi.fn(),
  previewEligibility: vi.fn(),
  activateModel: vi.fn(),
  rollbackModel: vi.fn(),
  refreshAssessments: vi.fn(),
  retryQueues: vi.fn(),
  settings: vi.fn(),
  settingHistory: vi.fn(),
  schedulePreview: vi.fn(),
  updateSetting: vi.fn(),
  resetSetting: vi.fn(),
  setRuntimePause: vi.fn(),
  report: vi.fn(),
  downloadReport: vi.fn(),
  downloadJobs: vi.fn(),
  downloadModel: vi.fn(),
}));
vi.mock("../features/auth/hooks/useAuth", () => ({ useAuth: () => ({ user: state.user, hasPermission: () => state.permission }) }));
vi.mock("../features/ai_management/apis/ai_management_api", () => ({ aiManagementApi: state }));
vi.mock("../app/layouts/app_layout", () => ({ default: ({ children }: { children: React.ReactNode }) => <>{children}</> }));
import AiManagementPage from "../features/ai_management/pages/ai_management_page";

beforeEach(() => {
  vi.clearAllMocks();
  localStorage.clear();
  state.user = { role: "CEO" };
  state.permission = true;
  state.status.mockResolvedValue({
    operationalStatus: "DEGRADED", schedulerHeartbeatAt: "2026-11-25T12:00:00Z", heartbeatStale: true,
    operationalExplanation: "AI radi, ali ne postoji aktivan upotrebljiv model.", activeModel: null,
    lastCaptureAt: null, lastSnapshotAt: null, lastAssessmentRefreshAt: null, lastEligibilityCheckAt: null,
    lastTrainingAttemptAt: null, lastTrainingOutcome: null, lastPromotionDecision: null, lastPromotionReason: null,
    outbox: { pending: 7, processing: 0, failed: 0, oldestPending: "2026-11-25T11:00:00Z" },
    assessments: { pending: 0, processing: 0, failed: 1, oldestPending: null },
    readiness: { eligibleSamples: 123, newMatureSamples: 0, trainingSamples: null, evaluationSamples: null, classDistribution: [], trainingClassDistribution: null, evaluationClassDistribution: null, missingPrerequisites: ["Nedostaje 27 sazrelih primera."], explanation: "Provera još nije dostupna." },
    issues: [], nextSnapshotAt: null, nextTrainingAt: null,
    snapshots: { current: 0, limit: 50000, percentage: 0, warning: false },
    observations: { current: 2400, limit: 500000, percentage: 0.48, warning: false },
  });
  state.jobs.mockResolvedValue({ content: [], totalElements: 0, totalPages: 0, pageNumber: 0, pageSize: 20 });
  state.audit.mockResolvedValue({ content: [], totalElements: 0, totalPages: 0, pageNumber: 0, pageSize: 20, historicalCoverage: "Istorija počinje migracijom V009." });
  state.models.mockResolvedValue({ content: [], totalElements: 0, totalPages: 0, pageNumber: 0, pageSize: 10 });
  state.activations.mockResolvedValue({ content: [], totalElements: 0, totalPages: 0, pageNumber: 0, pageSize: 10 });
  state.datasets.mockResolvedValue({ content: [], totalElements: 0, totalPages: 0, pageNumber: 0, pageSize: 10 });
  state.startTraining.mockResolvedValue({ jobId: "11111111-1111-1111-1111-111111111111", status: "QUEUED", reused: false });
  state.job.mockResolvedValue({ id: "11111111-1111-1111-1111-111111111111", type: "MANUAL_TRAINING", status: "QUEUED", startedAt: "2026-11-26T12:00:00Z", completedAt: null, durationMs: null, outcome: null, error: null, details: null, scheduleKey: "MANUAL:test", grouped: false, executionCount: 1, successfulCount: 0, unsuccessfulCount: 1, triggerType: "MANUAL", actorId: 7, parentJobId: null, progressCurrent: 0, progressTotal: null, heartbeatAt: null });
  state.settings.mockResolvedValue([{ key: "tree.maximum-depth", group: "Trening", currentValue: "5", defaultValue: "5", dataType: "INTEGER", minimum: "2", maximum: "20", allowedValues: [], description: "Maksimalna dubina stabla.", impact: "Veće stablo je složenije.", updatedAt: null, updatedBy: null, updatedByName: null, version: 0, overridden: false }]);
  state.settingHistory.mockResolvedValue([]);
  state.schedulePreview.mockResolvedValue({ timeZone: "Europe/Belgrade", nextSnapshotAt: "2026-11-27T01:15:00Z", nextTrainingAt: "2026-11-29T02:00:00Z", automaticProcessingPaused: false, snapshotsPaused: false, trainingPaused: false });
  state.setRuntimePause.mockResolvedValue({});
  state.report.mockResolvedValue({
    from: "2026-11-20T00:00:00Z", to: "2026-11-27T00:00:00Z", generatedAt: "2026-11-26T12:00:00Z",
    intervalSemantics: "Poluotvoreni UTC interval.",
    counts: { processedRequisitions: 12, generatedAssessments: 24, operationalErrors: 1, retryAttempts: 2, trainingAttempts: 1, promotedModels: 1, rejectedModels: 0, keptActiveModels: 0 },
    trainingDecisions: [], riskTrend: [], highRiskTransitions: [], historicalLimitations: ["Istorija počinje migracijom V001."],
  });
  state.downloadReport.mockResolvedValue(undefined);
  state.downloadJobs.mockResolvedValue(undefined);
  state.downloadModel.mockResolvedValue(undefined);
});

it("explains a missing active model and operational degradation", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);
  expect(await screen.findByText("AI model nije dostupan. Kupci sa dovoljnim podacima trenutno ne mogu dobiti procenu rizika.")).toBeInTheDocument();
  expect(screen.getByText("DEGRADED")).toBeInTheDocument();
  expect(screen.getByText(/heartbeat je zastareo/)).toBeInTheDocument();
  expect(screen.getByText("Nedostaje 27 sazrelih primera.")).toBeInTheDocument();
});

it("loads the functional jobs and audit tab", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);
  fireEvent.click(screen.getByRole("button", { name: "Poslovi i audit" }));
  expect(await screen.findByText("Istorija poslova")).toBeInTheDocument();
  expect(await screen.findByText("Istorija počinje migracijom V009.")).toBeInTheDocument();
  expect(state.jobs).toHaveBeenCalled();
  expect(state.audit).toHaveBeenCalled();
});

it("allows grouped capture jobs to be expanded into individual executions", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);
  fireEvent.click(screen.getByRole("button", { name: "Poslovi i audit" }));
  const grouping = await screen.findByRole("checkbox", { name: "Grupiši CAPTURE po satu" });
  expect(grouping).toBeChecked();

  fireEvent.click(grouping);

  await waitFor(() => expect(state.jobs).toHaveBeenCalledWith(expect.stringContaining("groupCapture=false"), expect.any(AbortSignal)));
});

it("shows an honest empty model registry without fabricated data", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);

  fireEvent.click(screen.getByRole("button", { name: "Modeli" }));

  expect(await screen.findByText("Nijedan AI model još nije treniran ili aktiviran.")).toBeInTheDocument();
  expect(await screen.findByText("Nema sačuvanih aktivacija modela.")).toBeInTheDocument();
  expect(await screen.findByText("Nema sačuvanih skupova podataka.")).toBeInTheDocument();
  expect(state.models).toHaveBeenCalledWith(expect.stringContaining("size=10"), expect.any(AbortSignal));
  expect(state.activations).toHaveBeenCalled();
  expect(state.datasets).toHaveBeenCalled();
  expect(state.model).not.toHaveBeenCalled();
  expect(state.compareModels).not.toHaveBeenCalled();
});

it("requires confirmation before submitting durable manual training and restores its job", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);

  fireEvent.click(await screen.findByRole("button", { name: "Pokreni trening sada" }));
  expect(state.startTraining).not.toHaveBeenCalled();
  expect(screen.getByRole("dialog", { name: "Pokrenuti trening sada?" })).toBeInTheDocument();

  fireEvent.click(screen.getByRole("button", { name: "Potvrdi" }));

  await waitFor(() => expect(state.startTraining).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(state.job).toHaveBeenCalledWith(
    "11111111-1111-1111-1111-111111111111",
    expect.any(AbortSignal),
  ));
  expect(await screen.findByText("MANUAL_TRAINING")).toBeInTheDocument();
  expect(localStorage.getItem("ai-management-command-jobs")).toContain("11111111-1111-1111-1111-111111111111");
});

it("does not load management data without both CEO role and ai.manage", () => {
  state.permission = false;

  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);

  expect(screen.queryByText("Upravljanje AI modelima")).not.toBeInTheDocument();
  expect(state.status).not.toHaveBeenCalled();
});

it("loads settings and requires a reason before pausing automatic work", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);
  fireEvent.click(screen.getByRole("button", { name: "Podešavanja" }));

  expect(await screen.findByText("Maksimalna dubina stabla.")).toBeInTheDocument();
  expect(screen.getByText(/Sledeći trening/)).toBeInTheDocument();
  fireEvent.click(screen.getAllByRole("button", { name: "Pauziraj" })[0]);
  expect(state.setRuntimePause).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText("Razlog"), { target: { value: "Planirano održavanje" } });
  fireEvent.click(screen.getByRole("button", { name: "Potvrdi" }));
  await waitFor(() => expect(state.setRuntimePause).toHaveBeenCalledWith(
    "TRAINING", true, "Planirano održavanje",
  ));
});

it("shows exactly five functional sections and loads the operational report", async () => {
  render(<MemoryRouter><AiManagementPage /></MemoryRouter>);
  const navigation = screen.getByRole("navigation", { name: "AI upravljanje" });
  expect(navigation.querySelectorAll("button")).toHaveLength(5);
  fireEvent.click(screen.getByRole("button", { name: "Izveštaji" }));
  expect(await screen.findByText("Operativna statistika")).toBeInTheDocument();
  expect(screen.getByText("12")).toBeInTheDocument();
  expect(screen.getByText("Istorija počinje migracijom V001.")).toBeInTheDocument();
  expect(state.report).toHaveBeenCalledWith(expect.stringContaining("from="), expect.any(AbortSignal));
  fireEvent.click(screen.getByRole("button", { name: "Preuzmi CSV" }));
  await waitFor(() => expect(state.downloadReport).toHaveBeenCalledWith(expect.any(String), "csv"));
});
