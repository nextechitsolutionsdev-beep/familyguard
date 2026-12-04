import { DynamicModule, Global, Module } from '@nestjs/common';
import { APP_FILTER, APP_GUARD } from '@nestjs/core';
import { AccessService } from './access/access.service';
import { AdminController } from './admin/admin.controller';
import { AdminGuard } from './admin/admin.guard';
import { RouterReportsController } from './admin/router-reports.controller';
import { AuthController } from './auth/auth.controller';
import { AuthService } from './auth/auth.service';
import { GoogleService } from './auth/google.service';
import { ParentAuthGuard } from './auth/parent-auth.guard';
import { ChildrenController } from './children/children.controller';
import { AuditService } from './common/audit.service';
import { AllExceptionsFilter } from './common/errors';
import { RateLimitGuard } from './common/rate-limit';
import { AppConfig, CONFIG } from './config/config';
import { ControlsController } from './controls/controls.controller';
import { DatabaseService } from './database/database.service';
import { DeviceApiController } from './device-api/device-api.controller';
import { DeviceAuthGuard } from './device-api/device-auth.guard';
import { DevicesController } from './devices/devices.controller';
import { HealthController } from './health/health.controller';
import { IconsController } from './icons/icons.controller';
import { NotificationsController } from './notifications/notifications.controller';
import { NotificationsService } from './notifications/notifications.service';
import { PolicyService } from './policy/policy.service';
import { ReportsController } from './reports/reports.controller';
import { WebController } from './web/web.controller';

/**
 * Root module. Kept as one deployable ("modular monolith"); folders map to future modules/services.
 */
@Global()
@Module({})
export class AppModule {
  static forRoot(config: AppConfig): DynamicModule {
    return {
      module: AppModule,
      controllers: [
        HealthController,
        AuthController,
        ChildrenController,
        DevicesController,
        ControlsController,
        ReportsController,
        NotificationsController,
        DeviceApiController,
        IconsController,
        WebController,
        AdminController,
        RouterReportsController,
      ],
      providers: [
        { provide: CONFIG, useValue: config },
        DatabaseService,
        AuditService,
        AccessService,
        AuthService,
        GoogleService,
        ParentAuthGuard,
        AdminGuard,
        DeviceAuthGuard,
        PolicyService,
        NotificationsService,
        { provide: APP_GUARD, useClass: RateLimitGuard },
        { provide: APP_FILTER, useClass: AllExceptionsFilter },
      ],
      exports: [DatabaseService],
    };
  }
}
