import { useState } from "react";
import { Navigate } from "react-router-dom";
import AppLayout from "../../../app/layouts/app_layout";
import { APP_ROUTES } from "../../../app/routes";
import { PERMISSIONS } from "../../../roles/permissions";
import { useAuth } from "../../auth/hooks/useAuth";
import { AiJobsAudit } from "../components/ai_jobs_audit";
import { AiModelsRegistry } from "../components/ai_models_registry";
import { AiStatusOverview } from "../components/ai_status_overview";
import { AiSettingsPanel } from "../components/ai_settings_panel";
import { AiReportsPanel } from "../components/ai_reports_panel";

export default function AiManagementPage() {
  const { user, hasPermission } = useAuth();
  const [tab, setTab] = useState<"overview" | "models" | "jobs" | "reports" | "settings">("overview");
  if (!user) return <Navigate to={APP_ROUTES.login} replace />;
  if (user.role !== "CEO" || !hasPermission(PERMISSIONS.AI_MANAGE)) return <Navigate to={APP_ROUTES.home} replace />;
  return <AppLayout><main className="w-full min-w-0 px-4 pb-28 pt-6 sm:px-6 lg:px-10 lg:pb-12 xl:px-12"><h1 className="text-3xl font-bold text-yale-blue">Upravljanje AI modelima</h1><p className="mt-2 text-graphite/70">Praćenje rada AI podsistema, modela, poslova i audit događaja.</p><nav className="my-6 flex flex-wrap gap-2 border-b border-dust-grey" aria-label="AI upravljanje"><button onClick={() => setTab("overview")} className={`px-4 py-3 font-semibold ${tab === "overview" ? "border-b-2 border-yale-blue text-yale-blue" : "text-graphite/65"}`}>Pregled</button><button onClick={() => setTab("models")} className={`px-4 py-3 font-semibold ${tab === "models" ? "border-b-2 border-yale-blue text-yale-blue" : "text-graphite/65"}`}>Modeli</button><button onClick={() => setTab("jobs")} className={`px-4 py-3 font-semibold ${tab === "jobs" ? "border-b-2 border-yale-blue text-yale-blue" : "text-graphite/65"}`}>Poslovi i audit</button><button onClick={() => setTab("reports")} className={`px-4 py-3 font-semibold ${tab === "reports" ? "border-b-2 border-yale-blue text-yale-blue" : "text-graphite/65"}`}>Izveštaji</button><button onClick={() => setTab("settings")} className={`px-4 py-3 font-semibold ${tab === "settings" ? "border-b-2 border-yale-blue text-yale-blue" : "text-graphite/65"}`}>Podešavanja</button></nav>{tab === "overview" ? <AiStatusOverview /> : tab === "models" ? <AiModelsRegistry /> : tab === "jobs" ? <AiJobsAudit /> : tab === "reports" ? <AiReportsPanel /> : <AiSettingsPanel />}</main></AppLayout>;
}
