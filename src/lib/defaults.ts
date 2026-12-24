import { ActivityEntity, AppDatabaseState, SettingsEntity, StationEntity, WalletEntity } from '../types';

export const CURRENT_SCHEMA_VERSION = 4;

export function defaultSettings(): SettingsEntity {
  return {
    businessName: 'PlusZone Game Counter',
    currency: 'ETB',
    timedIntervalMinutes: 10,
    roundingPolicy: 'ROUND_UP',
    autoStartTimerOnFirstAdd: false,
    floatingBubbleEnabled: true,
    quickExtraAmountsCsv: '5,10,50,100,200',
    quickDepositAmountsCsv: '20,40,50,100,200',
    erpEnabled: false,
    erpBaseUrl: '',
    erpApiKey: '',
  };
}

export function defaultStations(): StationEntity[] {
  return [
    { id: 'ps5_1', name: 'PS5 1', sortOrder: 1, isEnabled: true },
    { id: 'ps5_2', name: 'PS5 2', sortOrder: 2, isEnabled: true },
    { id: 'ps4_1', name: 'PS4 1', sortOrder: 3, isEnabled: true },
    { id: 'ps4_2', name: 'PS4 2', sortOrder: 4, isEnabled: true },
    { id: 'ps4_3', name: 'PS4 3', sortOrder: 5, isEnabled: true },
    { id: 'ps4_4', name: 'PS4 4', sortOrder: 6, isEnabled: true },
    { id: 'vr_1', name: 'VR', sortOrder: 7, isEnabled: true },
  ];
}

export function defaultActivities(): ActivityEntity[] {
  return [
    // PS5 1
    { id: 'ps5_1_fc27', stationId: 'ps5_1', name: 'FC27 Single Player', type: 'FC', billingMode: 'GAME', pricePerGameEtb: 20, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
    { id: 'ps5_1_gta6', stationId: 'ps5_1', name: 'GTA 6', type: 'GTA', billingMode: 'TIME', pricePerGameEtb: 0, timedPricePerIntervalEtb: 30, sortOrder: 2, isEnabled: true },
    // PS5 2
    { id: 'ps5_2_fc27', stationId: 'ps5_2', name: 'FC27 Single Player', type: 'FC', billingMode: 'GAME', pricePerGameEtb: 20, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
    { id: 'ps5_2_gta6', stationId: 'ps5_2', name: 'GTA 6', type: 'GTA', billingMode: 'TIME', pricePerGameEtb: 0, timedPricePerIntervalEtb: 30, sortOrder: 2, isEnabled: true },
    // PS4 1 (Car Simulator is the only game supporting both per-game and timer billing)
    { id: 'ps4_1_fc27', stationId: 'ps4_1', name: 'FC27 Single Player', type: 'FC', billingMode: 'GAME', pricePerGameEtb: 15, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
    { id: 'ps4_1_gta5', stationId: 'ps4_1', name: 'GTA 5', type: 'GTA', billingMode: 'TIME', pricePerGameEtb: 0, timedPricePerIntervalEtb: 15, sortOrder: 2, isEnabled: true },
    { id: 'ps4_1_car', stationId: 'ps4_1', name: 'Car Simulator', type: 'CAR', billingMode: 'BOTH', pricePerGameEtb: 20, timedPricePerIntervalEtb: 20, sortOrder: 3, isEnabled: true },
    // PS4 2
    { id: 'ps4_2_fc27', stationId: 'ps4_2', name: 'FC27 Single Player', type: 'FC', billingMode: 'GAME', pricePerGameEtb: 15, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
    { id: 'ps4_2_gta5', stationId: 'ps4_2', name: 'GTA 5', type: 'GTA', billingMode: 'TIME', pricePerGameEtb: 0, timedPricePerIntervalEtb: 15, sortOrder: 2, isEnabled: true },
    // PS4 3
    { id: 'ps4_3_fc27', stationId: 'ps4_3', name: 'FC27 Single Player', type: 'FC', billingMode: 'GAME', pricePerGameEtb: 15, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
    { id: 'ps4_3_gta5', stationId: 'ps4_3', name: 'GTA 5', type: 'GTA', billingMode: 'TIME', pricePerGameEtb: 0, timedPricePerIntervalEtb: 15, sortOrder: 2, isEnabled: true },
    // PS4 4
    { id: 'ps4_4_fc27', stationId: 'ps4_4', name: 'FC27 Single Player', type: 'FC', billingMode: 'GAME', pricePerGameEtb: 15, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
    { id: 'ps4_4_gta5', stationId: 'ps4_4', name: 'GTA 5', type: 'GTA', billingMode: 'TIME', pricePerGameEtb: 0, timedPricePerIntervalEtb: 15, sortOrder: 2, isEnabled: true },
    // VR
    { id: 'vr_1_games', stationId: 'vr_1', name: 'VR Games', type: 'VR', billingMode: 'GAME', pricePerGameEtb: 30, timedPricePerIntervalEtb: 0, sortOrder: 1, isEnabled: true },
  ];
}

export function defaultWallets(): WalletEntity[] {
  return [
    { id: 'cash', name: 'Cash', isDigital: false, isErpConnected: false, isEnabled: true, sortOrder: 1 },
    { id: 'telebirr', name: 'Telebirr', isDigital: true, isErpConnected: false, isEnabled: true, sortOrder: 2 },
    { id: 'cbe', name: 'CBE', isDigital: true, isErpConnected: false, isEnabled: true, sortOrder: 3 },
    { id: 'ebirr', name: 'E-birr', isDigital: true, isErpConnected: false, isEnabled: true, sortOrder: 4 },
  ];
}

export function createInitialDatabaseState(): AppDatabaseState {
  return {
    schemaVersion: CURRENT_SCHEMA_VERSION,
    stations: defaultStations(),
    activities: defaultActivities(),
    sessions: [],
    extras: [],
    customers: [],
    wallets: defaultWallets(),
    payments: [],
    auditLogs: [],
    settings: defaultSettings(),
    bubble: {
      x: 24,
      y: 24,
      isExpanded: false,
    },
  };
}
