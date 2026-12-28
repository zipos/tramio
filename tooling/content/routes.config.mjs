// Which GTFS trips the embedded tours are cut from.
//
// `pattern` pins the ZTM route + direction, `from`/`to` cut the trip to the
// authored corridor. Stop names are GTFS `stop_name` values.

/** @typedef {{ id: string, lines: string[], gtfsLine: string, headsign: string, from: string, to: string, mode: 'bus' | 'tram' }} RouteConfig */

/** @type {RouteConfig[]} */
export const ROUTES = [
  {
    id: 'warsaw-bus-713-716-west',
    lines: ['713', '716'],
    gtfsLine: '716',
    headsign: 'Piastów Ogińskiego',
    from: 'Cm. Wolski',
    to: 'Karolin',
    mode: 'bus',
  },
  {
    id: 'warsaw-bus-713-716-east',
    lines: ['713', '716'],
    gtfsLine: '716',
    headsign: 'Cm. Wolski',
    from: 'Karolin',
    to: 'Cm. Wolski',
    mode: 'bus',
  },
  {
    id: 'warsaw-tram-13-east',
    lines: ['13'],
    gtfsLine: '13',
    headsign: 'Kawęczyńska - Bazylika',
    from: 'Cm. Wolski',
    to: 'Kawęczyńska - Bazylika',
    mode: 'tram',
  },
  {
    id: 'warsaw-tram-11-south',
    lines: ['11'],
    gtfsLine: '11',
    headsign: 'Sielce',
    from: 'Cm. Wolski',
    to: 'Sielce',
    mode: 'tram',
  },
  {
    id: 'warsaw-bus-180-north',
    lines: ['180'],
    gtfsLine: '180',
    headsign: 'Chomiczówka',
    from: 'Wilanów',
    to: 'PKP Powązki',
    mode: 'bus',
  },
  {
    id: 'warsaw-bus-180-south',
    lines: ['180'],
    gtfsLine: '180',
    headsign: 'Wilanów',
    from: 'PKP Powązki',
    to: 'Wilanów',
    mode: 'bus',
  },
  {
    id: 'warsaw-bus-175-centre',
    lines: ['175'],
    gtfsLine: '175',
    headsign: 'Pl. Piłsudskiego',
    from: 'Lotnisko Chopina',
    to: 'Pl. Piłsudskiego',
    mode: 'bus',
  },
];
