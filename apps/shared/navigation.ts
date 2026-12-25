import { z } from "zod";
const destination = z.strictObject({
  task: z.uuid().optional(),
  event: z.uuid().optional(),
});
const form = destination.extend({
  subject: z.string().regex(/^[0-9a-f]{64}$/),
});
function fields(params: URLSearchParams) {
  const values = Object.fromEntries(params);
  if (Object.keys(values).length !== params.size) return null;
  return values;
}
export const target = (params: URLSearchParams) =>
  destination.safeParse(fields(params)).data;
export const session = (params: URLSearchParams) =>
  form.safeParse(fields(params)).data;
