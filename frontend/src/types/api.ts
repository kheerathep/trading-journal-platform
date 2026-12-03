export interface ApiErrorResponse {
  timestamp: string;
  status: number;
  errorCode: string;
  message: string;
  path: string;
  validationErrors: Record<string, string> | null;
}

export class ApiRequestError extends Error {
  public readonly status: number;
  public readonly errorCode: string;
  public readonly validationErrors: Record<string, string> | null;

  constructor(
    status: number,
    errorCode: string,
    message: string,
    validationErrors: Record<string, string> | null = null,
  ) {
    super(message);
    this.name = 'ApiRequestError';
    this.status = status;
    this.errorCode = errorCode;
    this.validationErrors = validationErrors;
  }
}
