// Short names for the contract's schemas (generated into schema.d.ts from contracts/api.openapi.yaml).
import type { components } from './schema';

type Schemas = components['schemas'];

export type Run = Schemas['Run'];
export type RunPage = Schemas['RunPage'];
export type RunSummary = Schemas['RunSummary'];
export type RunStatus = Schemas['RunStatus'];
export type Step = Schemas['Step'];
export type ToolCall = Schemas['ToolCall'];
export type ToolStatus = Schemas['ToolStatus'];
export type PendingApproval = Schemas['PendingApproval'];
export type Decision = Schemas['ApprovalRequest']['decision'];
export type Problem = Schemas['Problem'];
export type RunEvent = Schemas['RunEvent'];
export type RunEventType = RunEvent['type'];
export type PriceSeries = Schemas['PriceSeries'];
export type PricePoint = Schemas['PricePoint'];
export type SourceArticle = Schemas['SourceArticle'];
export type Portfolio = Schemas['Portfolio'];
export type Position = Schemas['Position'];
export type WatchlistEntry = Schemas['WatchlistEntry'];
export type Order = Schemas['Order'];
export type MarketStatus = Schemas['MarketStatus'];
export type Refresh = Schemas['Refresh'];
