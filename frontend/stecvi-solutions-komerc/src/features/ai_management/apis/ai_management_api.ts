import { apiRequest, downloadAuthenticatedFile } from "../../../app/api/http_client";
import type { AiIssue, AiJob, AiModelDetail, AiModelSummary, AiOperationalReport, AiSchedulePreview, AiSetting, AiSettingHistory, AiStatus, AuditPage, CommandAccepted, EligibilityPreview, ModelActivation, ModelComparison, Page, TrainingDataset } from "../types/ai_management_types";

const commandHeaders = (idempotencyKey: string) => ({ "Idempotency-Key": idempotencyKey });

export const aiManagementApi = {
  status: (signal: AbortSignal) => apiRequest<AiStatus>("/api/ai/admin/status", { signal }),
  jobs: (query: string, signal: AbortSignal) => apiRequest<Page<AiJob>>(`/api/ai/admin/jobs?${query}`, { signal }),
  job: (id: string, signal: AbortSignal) => apiRequest<AiJob>(`/api/ai/admin/jobs/${id}`, { signal }),
  audit: (query: string, signal: AbortSignal) => apiRequest<AuditPage>(`/api/ai/admin/audit?${query}`, { signal }),
  acknowledge: (id: number) => apiRequest<AiIssue>(`/api/ai/admin/issues/${id}/acknowledge`, { method: "POST" }),
  models: (query: string, signal: AbortSignal) => apiRequest<Page<AiModelSummary>>(`/api/ai/admin/models?${query}`, { signal }),
  model: (id: string, signal: AbortSignal) => apiRequest<AiModelDetail>(`/api/ai/admin/models/${id}`, { signal }),
  activations: (query: string, signal: AbortSignal) => apiRequest<Page<ModelActivation>>(`/api/ai/admin/models/activations?${query}`, { signal }),
  datasets: (query: string, signal: AbortSignal) => apiRequest<Page<TrainingDataset>>(`/api/ai/admin/datasets?${query}`, { signal }),
  compareModels: (query: string, signal: AbortSignal) => apiRequest<ModelComparison>(`/api/ai/admin/models/compare?${query}`, { signal }),
  startTraining: (idempotencyKey: string) => apiRequest<CommandAccepted>("/api/ai/admin/training", { method: "POST", headers: commandHeaders(idempotencyKey) }),
  previewEligibility: () => apiRequest<EligibilityPreview>("/api/ai/admin/training/eligibility", { method: "POST" }),
  activateModel: (id: string, reason: string, idempotencyKey: string) => apiRequest<CommandAccepted>(`/api/ai/admin/models/${id}/activate`, { method: "POST", headers: commandHeaders(idempotencyKey), body: JSON.stringify({ reason }) }),
  rollbackModel: (reason: string, idempotencyKey: string) => apiRequest<CommandAccepted>("/api/ai/admin/models/rollback", { method: "POST", headers: commandHeaders(idempotencyKey), body: JSON.stringify({ reason }) }),
  refreshAssessments: (idempotencyKey: string) => apiRequest<CommandAccepted>("/api/ai/admin/assessments/refresh", { method: "POST", headers: commandHeaders(idempotencyKey) }),
  retryQueues: (scope: "OUTBOX" | "ASSESSMENT" | "ALL", reason: string, idempotencyKey: string) => apiRequest<CommandAccepted>("/api/ai/admin/queues/retry", { method: "POST", headers: commandHeaders(idempotencyKey), body: JSON.stringify({ scope, reason }) }),
  settings: (signal: AbortSignal) => apiRequest<AiSetting[]>("/api/ai/admin/settings", { signal }),
  settingHistory: (signal: AbortSignal) => apiRequest<AiSettingHistory[]>("/api/ai/admin/settings/history?size=100", { signal }),
  schedulePreview: (signal: AbortSignal) => apiRequest<AiSchedulePreview>("/api/ai/admin/settings/schedule-preview", { signal }),
  updateSetting: (key: string, value: string, reason: string, expectedVersion: number) => apiRequest<AiSetting>(`/api/ai/admin/settings/${encodeURIComponent(key)}`, { method: "PUT", body: JSON.stringify({ value, reason, expectedVersion }) }),
  resetSetting: (key: string, reason: string) => apiRequest<AiSetting>(`/api/ai/admin/settings/${encodeURIComponent(key)}/reset`, { method: "POST", body: JSON.stringify({ reason }) }),
  setRuntimePause: (scope: "TRAINING" | "SNAPSHOTS" | "ALL", paused: boolean, reason: string) => apiRequest<AiSetting>(`/api/ai/admin/runtime/${scope}`, { method: "POST", body: JSON.stringify({ paused, reason }) }),
  report: (query: string, signal: AbortSignal) => apiRequest<AiOperationalReport>(`/api/ai/admin/report?${query}&format=json`, { signal }),
  downloadReport: (query: string, format: "csv" | "pdf") => downloadAuthenticatedFile(
    `/api/ai/admin/report?${query}&format=${format}`,
    `ai-operativni-izvestaj.${format}`,
    "AI izveštaj nije preuzet.",
  ),
  downloadJobs: (query: string, format: "csv" | "pdf") => downloadAuthenticatedFile(
    `/api/ai/admin/jobs/export?${query}&format=${format}`,
    `ai-poslovi.${format}`,
    "Istorija AI poslova nije preuzeta.",
  ),
  downloadModel: (id: string, format: "csv" | "pdf") => downloadAuthenticatedFile(
    `/api/ai/admin/models/${id}/export?format=${format}`,
    `ai-model.${format}`,
    "Metrike modela nisu preuzete.",
  ),
};
