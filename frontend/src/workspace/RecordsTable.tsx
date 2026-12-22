import { useLocale } from '../i18n/locale-context'
import { formatTime } from './format'
import type { RecordRow } from './recordFields'

type RecordsTableProps = {
  rows: RecordRow[]
  columns: string[]
}

export function RecordsTable({ rows, columns }: RecordsTableProps) {
  const { t, locale } = useLocale()

  return (
    <div className="table-scroll">
      <table className="records-table">
        <thead>
          <tr>
            <th scope="col">{t('recordTime')}</th>
            {columns.length > 0 ? (
              columns.map((column) => (
                <th scope="col" key={column}>
                  {column}
                </th>
              ))
            ) : (
              <th scope="col">{t('recordPayload')}</th>
            )}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.key}>
              <td className="cell-time">
                <time dateTime={new Date(row.ts).toISOString()}>{formatTime(locale, row.ts)}</time>
              </td>
              {columns.length > 0 ? (
                columns.map((column) => <td key={column}>{row.fields[column] ?? ''}</td>)
              ) : (
                <td>
                  <code>{row.raw}</code>
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
