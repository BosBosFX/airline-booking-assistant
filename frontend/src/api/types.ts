// Hand-written from docs/api/assistant-openapi.yaml (ChatRequest, SourceRef, ProblemDetail).

export interface ChatRequest {
  conversationId: string;
  message: string;
}

export interface SourceRef {
  source: string;
  title: string;
  section: string;
}

export interface FieldError {
  field: string;
  message: string;
}

export interface ProblemDetail {
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  code?: string;
  correlationId?: string;
  errors?: FieldError[];
}

// What the UI shows for any failure: built from a ProblemDetail or from a client-side text (no code).
export interface ChatError {
  title: string;
  detail?: string;
  code?: string;
  correlationId?: string;
  errors?: FieldError[];
}
