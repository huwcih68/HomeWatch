import { ArgumentsHost, Catch, ExceptionFilter, HttpException } from '@nestjs/common';
import type { Response } from 'express';

export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) { super(message); }
}
export function allowed(value: unknown): asserts value {
  if (!value) throw new ApiError(403, 'permission-denied', 'Không có quyền hoặc liên kết đã hết hiệu lực.');
}
export function valid(value: unknown): asserts value {
  if (!value) throw new ApiError(400, 'invalid-argument', 'Dữ liệu không hợp lệ.');
}
export function fresh(value: unknown): asserts value {
  if (!value) throw new ApiError(409, 'failed-precondition', 'Dữ liệu đã cũ hoặc yêu cầu đã hết hiệu lực.');
}
export function tooMany(): never {
  throw new ApiError(429, 'resource-exhausted', 'Quá nhiều yêu cầu. Vui lòng thử lại sau.');
}
export function unauthorized(): never {
  throw new ApiError(401, 'unauthenticated', 'Vui lòng xác thực lại.');
}

@Catch()
export class ErrorFilter implements ExceptionFilter {
  catch(error: unknown, context: ArgumentsHost) {
    const response = context.switchToHttp().getResponse<Response>();
    if (response.headersSent) return;
    if (error instanceof ApiError) {
      if (error.status === 429) response.set('Retry-After', '60');
      response.status(error.status).json({code: error.code, message: error.message});
    } else if (error instanceof HttpException && error.getStatus() < 500) {
      response.status(error.getStatus()).json({code: 'invalid-argument', message: 'Yêu cầu không hợp lệ.'});
    } else {
      // No tokens, user identifiers, database connection strings or request bodies in logs.
      console.error('API dependency or internal failure');
      response.status(503).json({code: 'unavailable', message: 'Dịch vụ tạm thời không khả dụng.'});
    }
  }
}
