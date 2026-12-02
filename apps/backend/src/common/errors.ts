import { ArgumentsHost, Catch, ExceptionFilter, HttpException, Logger } from '@nestjs/common';
import { Response } from 'express';
import { ZodType } from 'zod';

/**
 * Application error with a stable machine-readable `code`.
 * Clients (dashboard, child app) translate the code into the user's language.
 */
export class AppError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message?: string,
    readonly details?: unknown,
  ) {
    super(message ?? code);
  }
}

export const notFound = (what: string) => new AppError(404, `${what.toUpperCase()}_NOT_FOUND`);

/** Validates untrusted input against a zod schema or throws a 400 VALIDATION_ERROR. */
export function parse<T>(schema: ZodType<T, any, any>, data: unknown): T {
  const result = schema.safeParse(data ?? {});
  if (!result.success) {
    throw new AppError(400, 'VALIDATION_ERROR', 'Invalid request', result.error.flatten());
  }
  return result.data;
}

/** Converts every error into `{ error: { code, message, details } }`. */
@Catch()
export class AllExceptionsFilter implements ExceptionFilter {
  private readonly logger = new Logger('Errors');

  catch(exception: unknown, host: ArgumentsHost) {
    const res = host.switchToHttp().getResponse<Response>();
    if (exception instanceof AppError) {
      res.status(exception.status).json({ error: { code: exception.code, message: exception.message, details: exception.details } });
      return;
    }
    if (exception instanceof HttpException) {
      const status = exception.getStatus();
      const code = status === 404 ? 'ROUTE_NOT_FOUND' : status === 413 ? 'PAYLOAD_TOO_LARGE' : status === 400 ? 'BAD_REQUEST' : 'HTTP_ERROR';
      res.status(status).json({ error: { code, message: exception.message } });
      return;
    }
    // Malformed JSON bodies surface as SyntaxError from the body parser.
    if (exception instanceof SyntaxError) {
      res.status(400).json({ error: { code: 'BAD_JSON', message: 'Malformed JSON body' } });
      return;
    }
    this.logger.error(exception instanceof Error ? exception.stack : String(exception));
    res.status(500).json({ error: { code: 'INTERNAL_ERROR', message: 'Something went wrong' } });
  }
}
