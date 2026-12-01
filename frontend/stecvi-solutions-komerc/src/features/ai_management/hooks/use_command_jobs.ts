import { useCallback, useEffect, useState } from "react";
import { aiManagementApi } from "../apis/ai_management_api";
import type { AiJob } from "../types/ai_management_types";

const STORAGE_KEY = "ai-management-command-jobs";
const TERMINAL = new Set(["COMPLETED", "SKIPPED", "FAILED", "ABANDONED"]);

function storedIds(): string[] {
  try {
    const value = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? "[]");
    return Array.isArray(value) ? value.filter(item => typeof item === "string").slice(0, 10) : [];
  } catch {
    return [];
  }
}

export function useCommandJobs() {
  const [ids, setIds] = useState<string[]>(storedIds);
  const [jobs, setJobs] = useState<AiJob[]>([]);
  const [error, setError] = useState("");

  const addJob = useCallback((id: string) => {
    setIds(previous => {
      const next = [id, ...previous.filter(value => value !== id)].slice(0, 10);
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
      return next;
    });
  }, []);

  useEffect(() => {
    if (ids.length === 0) return;
    let active = true;
    let timer: number | undefined;
    const load = async () => {
      const controller = new AbortController();
      try {
        const values = await Promise.all(ids.map(id => aiManagementApi.job(id, controller.signal)));
        if (!active) return;
        setJobs(values);
        setError("");
        if (values.some(job => !TERMINAL.has(job.status))) timer = window.setTimeout(load, 2000);
      } catch (requestError) {
        if (!active) return;
        setError(requestError instanceof Error ? requestError.message : "Status komande nije učitan.");
        timer = window.setTimeout(load, 4000);
      }
    };
    void load();
    return () => {
      active = false;
      if (timer !== undefined) window.clearTimeout(timer);
    };
  }, [ids]);

  return { jobs, error, addJob };
}
