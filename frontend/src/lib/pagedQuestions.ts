export async function loadQuestionPages<T extends { id: string }>(
  fetchPage: (page: number) => Promise<{ items: T[]; total: number; pageSize: number }>,
): Promise<T[]> {
  const first = await fetchPage(1);
  const pages = Math.ceil(first.total / first.pageSize);
  const items = [...first.items];
  for (let page = 2; page <= pages; page++) {
    const next = await fetchPage(page);
    items.push(...next.items);
  }
  return [...new Map(items.map(item => [item.id, item])).values()];
}
