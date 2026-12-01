export type CatalogItem = { provider: string; code: string; name: string };
export type Certification = { id: string; name: string; provider: string; code: string; version: string };
export type Media = { id: string; displayName: string };
export type Scenario = { id: string; title: string; kind: string; content: { stem?: { text?: string } } };
export type Option = { id: string; text: string; images: Media[] };
export type Question = {
  id: string;
  externalId?: string;
  status: string;
  type: string;
  scenarioId?: string;
  position?: number;
  content: {
    stem?: { text?: string } | string;
    explanation?: { text?: string } | string;
    interaction?: {
      options?: Array<{ id: string; content?: { text?: string } | string }>;
      statements?: Array<{ id: string; content?: { text?: string } | string }>;
      items?: Array<{ id: string; content?: { text?: string } | string }>;
    };
    answer?: {
      optionIds?: string[];
      values?: Record<string, boolean>;
      orderedIds?: string[];
    };
  };
  errorCount: number;
  warningCount: number;
};
